package org.telegram.utils.recorder.round;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Range;
import android.util.Size;
import android.view.Display;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import app.exteraless.camera.RoundVideoRearLenses;
import app.exteraless.camera.RoundVideoRearLenses.Endpoint;
import app.exteraless.camera.RoundVideoRearLenses.Lens;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

final class RoundVideoCameraController {

    interface Callback {
        void onConfigured(@NonNull CameraInfo info, boolean cameraSwitch);

        void onRecordingStarted();

        void onCameraSwitchStarted(@NonNull RoundVideoSession.CameraFacing facing);

        void onCameraSwitchFirstFrame();

        void onRecordingStopped();

        /** The active segment cannot continue, but the samples written so far stay valid. */
        void onSegmentInterrupted(@NonNull Exception error);

        void onError(@NonNull Exception error);
    }

    static final class CameraInfo {
        final RoundVideoSession.CameraFacing facing;
        final RoundVideoSession.CameraResolution cameraResolution;
        final RoundVideoSession.FrameRate frameRate;
        final Size recordingSize;
        final float maximumZoomRatio;
        final boolean torchAvailable;
        final float[] rearLensRatios;
        final float rearLensRatio;

        CameraInfo(
                RoundVideoSession.CameraFacing facing,
                RoundVideoSession.CameraResolution cameraResolution,
                RoundVideoSession.FrameRate frameRate,
                Size recordingSize,
                float maximumZoomRatio,
                boolean torchAvailable,
                float[] rearLensRatios,
                float rearLensRatio
        ) {
            this.facing = facing;
            this.cameraResolution = cameraResolution;
            this.frameRate = frameRate;
            this.recordingSize = recordingSize;
            this.maximumZoomRatio = maximumZoomRatio;
            this.torchAvailable = torchAvailable;
            this.rearLensRatios = rearLensRatios;
            this.rearLensRatio = rearLensRatio;
        }
    }

    /** What the controller does after the devices it is closing are gone. */
    private enum AfterClose {
        NONE,
        /** Open the camera for {@link #requestedFacing} again (sequential switch, recovery). */
        REOPEN,
        /** Create the single-camera session on the still open active device. */
        RETRY_SESSION,
        /** Continue a camera switch sequentially after a dual-active fallback. */
        CONTINUE_SWITCH,
        /** Submit the active repeating request (zoom) once the standby camera is gone. */
        APPLY_REQUEST
    }

    private static final class CameraSelection {
        final String id;
        final Endpoint endpoint;
        final Lens lens;
        final RoundVideoSession.CameraFacing facing;
        final CameraCharacteristics characteristics;
        final Size recordingSize;
        final int sourceCropSize;
        final RoundVideoSession.CameraResolution cameraResolution;
        final RoundVideoSession.FrameRate frameRate;
        final Range<Integer> fpsRange;
        final boolean physicalFpsKey;
        final float maximumZoomRatio;

        CameraSelection(
                Endpoint endpoint,
                Lens lens,
                RoundVideoSession.CameraFacing facing,
                OutputPair pair,
                RoundVideoSession.FrameRate frameRate,
                Range<Integer> fpsRange,
                boolean physicalFpsKey,
                float maximumZoomRatio
        ) {
            this.id = endpoint.deviceId;
            this.endpoint = endpoint;
            this.lens = lens;
            this.facing = facing;
            this.characteristics = endpoint.device;
            this.recordingSize = pair.recording;
            this.sourceCropSize = pair.cropSize;
            this.cameraResolution = pair.cameraResolution;
            this.frameRate = frameRate;
            this.fpsRange = fpsRange;
            this.physicalFpsKey = physicalFpsKey;
            this.maximumZoomRatio = maximumZoomRatio;
        }
    }

    private static final int PREVIEW_SHORT_SIDE = 720;
    private static final int MAXIMUM_SOURCE_SHORT_SIDE = 1088;
    private static final int MAXIMUM_SOURCE_LONG_SIDE = 1920;
    private static final int MAXIMUM_CROP_OVERSIZE_PERCENT = 15;
    private static final float MAXIMUM_UI_ZOOM_RATIO = 4f;
    private static final long FRAME_METRICS_PERIOD_NS = 5_000_000_000L;
    private static final long FRAME_GAP_WARNING_NS = 50_000_000L;
    private static final long FRAME_GAP_SEVERE_NS = 100_000_000L;
    private static final int TORCH_VERIFICATION_RETRY_FRAME = 3;
    private static final int TORCH_VERIFICATION_FAILURE_FRAME = 6;
    private static final long COMMON_START_TIMEOUT_MS = 3_000L;
    private static final long CAMERA_FIRST_FRAME_TIMEOUT_MS = 2_500L;

    private final Context context;
    private final CameraManager cameraManager;
    private final TextureView previewView;
    private final RoundVideoSession.OutputResolution outputResolution;
    private final int outputSize;
    private final int videoBitrate;
    private final RoundVideoSession.CameraResolution requestedCameraResolution;
    private final RoundVideoSession.FrameRate requestedFrameRate;
    private final boolean compositionEnabled;
    private final boolean startWithWideAngle;
    private final boolean concurrentSwitching;
    private final RoundVideoDiagnostics diagnostics;
    private final Callback callback;
    private final Rect zoomCropRect = new Rect();

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private String cameraId;
    private CameraCharacteristics characteristics;
    private volatile Size recordingSize;
    private volatile int sourceCropSize;
    private Surface previewSurface;
    private Surface recordingSurface;
    private Surface secondaryRecordingSurface;
    private RoundVideoGlProcessor glProcessor;
    private RoundVideoCodecRecorder recorder;
    private RoundVideoCodecRecorder commonStartRecorder;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CameraCaptureSession warmCaptureSession;
    private CaptureRequest.Builder repeatingBuilder;
    private CaptureRequest.Builder warmRepeatingBuilder;
    private RoundVideoMp4Writer writer;
    private volatile RoundVideoSession.CameraFacing requestedFacing;
    private RoundVideoSession.CameraFacing activeFacing;
    private RoundVideoSession.CameraFacing selectedFacing;
    private RoundVideoSession.CameraResolution activeCameraResolution;
    private RoundVideoSession.FrameRate activeFrameRate;
    private Range<Integer> activeFpsRange;
    private CameraSelection selectedCamera;
    private RoundVideoRearLenses rearLenses;
    private Lens requestedRearLens;
    private final Set<String> rejectedLensRoutes = new HashSet<>();
    private final Set<String> rejectedFastRoutes = new HashSet<>();
    private int captureSessionGeneration;
    private Runnable firstFrameTimeout;
    private Runnable logicalLensTimeout;
    private String reportedPhysicalId;
    private long timelineOffsetUs;
    private volatile float zoomProgress;
    private float maximumZoomRatio = 1f;
    private boolean torchEnabled;
    private boolean torchVerificationPending;
    private int torchVerificationFrames;
    private int torchVerificationRetries;
    private int requestGeneration;
    private int torchVerificationGeneration;
    private volatile boolean active;
    private boolean switchingCamera;
    private boolean notifySwitchCompletion;
    private volatile boolean awaitingSwitchPreviewFrame;
    private volatile boolean stopping;
    private volatile boolean previewTransformEnabled;
    private boolean frontConfigurationLogged;
    private boolean backConfigurationLogged;
    private int encoderFrameRate;
    private CameraSelection frontSelection;
    private CameraSelection backSelection;
    /** Both cameras of the session form an advertised concurrent pair; kept across segments. */
    private boolean dualPairSupported;
    /** Dual-active was given up for this session after a failure; never retried. */
    private boolean dualDisabled;
    /** The current segment streams both cameras, so a switch only swaps roles. */
    private boolean dualActiveMode;
    private boolean activeDualSessionConfigured;
    private boolean warmDualSessionConfigured;
    private boolean activeInputSecondary;
    private CameraDevice warmCameraDevice;
    private CameraSelection warmCameraSelection;
    private RoundVideoSession.CameraFacing pendingWarmSwitchFacing;
    /**
     * Every device handed to the controller by a current open request, until its onClosed.
     * Closing goes through {@link #closeDevice}, so no role field can leak a device.
     */
    private final ArrayList<CameraDevice> ownedDevices = new ArrayList<>();
    /** Owned devices whose close() was issued; their callbacks are ignored until onClosed. */
    private final ArrayList<CameraDevice> closingDevices = new ArrayList<>();
    /** Continuation run once every closing device has reported onClosed. */
    private AfterClose afterClose = AfterClose.NONE;
    /** Set on the main thread by {@link #release()}; the controller is not reusable after it. */
    private volatile boolean released;
    /** The main and warm open requests whose result may still be adopted; camera thread only. */
    private OpenRequest mainOpenRequest;
    private OpenRequest warmOpenRequest;
    /** Open requests without a first result yet; camera thread only. */
    private int unsettledOpenRequests;
    /** Camera thread to quit once {@link #unsettledOpenRequests} drops to zero after release. */
    private HandlerThread quitWhenOpensSettle;
    private long warmCameraOpenRequestedNs;
    private long cameraCloseRequestedNs;
    private long switchSelectionStartedNs;
    /** Display rotation the GL processor currently compensates; camera thread only. */
    private int appliedDisplayRotation;
    private long segmentStartedNs;
    private long cameraOpenRequestedNs;
    private long captureSessionRequestedNs;
    private long cameraSwitchStartedNs;
    private long previewFpsStartedNs;
    private long previewFrames;
    private long previewLastCallbackNs;
    private long previewLastTimestampNs;
    private long previewIntervalCount;
    private long previewIntervalTotalNs;
    private double previewIntervalSquaredTotalNs;
    private long previewIntervalMinimumNs;
    private long previewIntervalMaximumNs;
    private long previewGapsOver50Ms;
    private long previewGapsOver100Ms;
    private long previewTimestampFrames;
    private long previewTimestampFirstNs;
    private long previewTimestampLastNs;
    private long previewTimestampNonMonotonic;
    private long captureFpsFirstTimestampNs;
    private long captureFpsLastTimestampNs;
    private long captureFrames;
    private long captureLastCallbackNs;
    private long captureSensorIntervalCount;
    private long captureSensorIntervalTotalNs;
    private double captureSensorIntervalSquaredTotalNs;
    private long captureSensorIntervalMinimumNs;
    private long captureSensorIntervalMaximumNs;
    private long captureSensorGapsOver50Ms;
    private long captureSensorGapsOver100Ms;
    private long captureCallbackIntervalCount;
    private long captureCallbackIntervalTotalNs;
    private long captureCallbackIntervalMaximumNs;

    private final View.OnLayoutChangeListener layoutChangeListener = (
            view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom
    ) -> updatePreviewTransform();

    private final Runnable commonStartTimeoutRunnable = () -> {
        RoundVideoCodecRecorder pendingRecorder = commonStartRecorder;
        if (!active || stopping || pendingRecorder == null || recorder != pendingRecorder) return;
        commonStartRecorder = null;
        reportError(new IllegalStateException(
                "Timed out waiting for synchronized audio and video start"
        ));
    };

    RoundVideoCameraController(
            @NonNull Context context,
            @NonNull TextureView previewView,
            @NonNull RoundVideoSession.OutputResolution outputResolution,
            int videoBitrate,
            @NonNull RoundVideoSession.CameraResolution cameraResolution,
            @NonNull RoundVideoSession.FrameRate frameRate,
            boolean compositionEnabled,
            boolean startWithWideAngle,
            boolean concurrentSwitching,
            @NonNull RoundVideoDiagnostics diagnostics,
            @NonNull Callback callback
    ) {
        this.context = context.getApplicationContext();
        this.cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        this.previewView = previewView;
        this.outputResolution = outputResolution;
        this.outputSize = outputResolution.getSize();
        this.videoBitrate = videoBitrate;
        this.requestedCameraResolution = cameraResolution;
        this.requestedFrameRate = frameRate;
        this.compositionEnabled = compositionEnabled;
        this.startWithWideAngle = startWithWideAngle;
        this.concurrentSwitching = concurrentSwitching;
        this.diagnostics = diagnostics;
        this.callback = callback;
        previewView.addOnLayoutChangeListener(layoutChangeListener);
    }

    void startSegment(
            @NonNull RoundVideoMp4Writer writer,
            long timelineOffsetUs,
            @NonNull RoundVideoSession.CameraFacing facing
    ) {
        if (released) {
            diagnostics.log("camera segment start ignored: controller released");
            return;
        }
        ensureThread();
        this.writer = writer;
        this.timelineOffsetUs = timelineOffsetUs;
        requestedFacing = facing;
        active = true;
        stopping = false;
        commonStartRecorder = null;
        previewTransformEnabled = true;
        segmentStartedNs = SystemClock.elapsedRealtimeNanos();
        resetPreviewFrameMetrics();
        resetCaptureFpsMeasurement();
        diagnostics.log("camera segment start: facing=" + facing
                + ", timelineOffsetUs=" + timelineOffsetUs
                + ", textureAvailable=" + previewView.isAvailable());
        previewView.setSurfaceTextureListener(previewListener);
        maybeOpenCamera();
    }

    boolean setCameraFacing(@NonNull RoundVideoSession.CameraFacing facing) {
        requestedFacing = facing;
        Handler handler = cameraHandler;
        if (!active || handler == null) return false;
        handler.post(() -> switchCameraIfNeeded(facing));
        return true;
    }

    boolean selectRearLens(float ratio) {
        Handler handler = cameraHandler;
        if (!active || handler == null) return false;
        return handler.post(() -> switchRearLensIfNeeded(ratio));
    }

    boolean setZoom(float progress) {
        zoomProgress = clamp(progress, 0f, 1f);
        Handler handler = cameraHandler;
        if (!active || handler == null) return false;
        handler.removeCallbacks(applyZoomRunnable);
        handler.post(applyZoomRunnable);
        return true;
    }

    boolean setTorchEnabled(boolean enabled) {
        Handler handler = cameraHandler;
        if (!active || handler == null) return false;
        handler.post(() -> {
            torchEnabled = enabled;
            torchVerificationPending = isTorchAvailable();
            torchVerificationFrames = 0;
            torchVerificationRetries = 0;
            diagnostics.log("torch requested: enabled=" + enabled
                    + ", available=" + isTorchAvailable()
                    + ", cameraId=" + cameraId
                    + ", facing=" + activeFacing);
            applyRepeatingRequest();
        });
        return true;
    }

    boolean stopSegment() {
        Handler handler = cameraHandler;
        if (!active || stopping || handler == null) return false;
        stopping = true;
        previewTransformEnabled = false;
        diagnostics.log("camera segment stop requested");
        handler.post(() -> {
            active = false;
            cancelCommonStartWait();
            if (recorder != null) {
                long stopPresentationTimeUs = recorder.requestStop();
                if (glProcessor != null && stopPresentationTimeUs != Long.MAX_VALUE) {
                    glProcessor.stopRecordingAt(stopPresentationTimeUs);
                }
            }
            closeCameraAndSurfaces();
            if (recorder != null) {
                recorder.stop();
                recorder = null;
            }
            stopping = false;
            callback.onRecordingStopped();
        });
        return true;
    }

    void release() {
        released = true;
        active = false;
        previewView.setSurfaceTextureListener(null);
        previewView.removeOnLayoutChangeListener(layoutChangeListener);
        Handler handler = cameraHandler;
        HandlerThread thread = cameraThread;
        cameraHandler = null;
        cameraThread = null;
        if (handler == null || thread == null) return;
        handler.post(() -> {
            cancelCommonStartWait();
            if (recorder != null) {
                long stopPresentationTimeUs = recorder.requestStop();
                if (glProcessor != null && stopPresentationTimeUs != Long.MAX_VALUE) {
                    glProcessor.stopRecordingAt(stopPresentationTimeUs);
                }
            }
            closeCameraAndSurfaces();
            if (recorder != null) {
                recorder.stop();
                recorder = null;
            }
            if (unsettledOpenRequests > 0) {
                // A result posted to a quit looper is dropped and its device never closed, so
                // the thread lives until every open request has answered.
                diagnostics.log("release waits for camera open results: pending="
                        + unsettledOpenRequests);
                quitWhenOpensSettle = thread;
            } else {
                thread.quitSafely();
            }
        });
    }

    /**
     * Issues one camera open with its own callback. Only the request still current for its role
     * when the device opens may hand it to the controller; a released, stopped or superseded
     * request closes the device it receives.
     */
    @SuppressLint("MissingPermission")
    private void openCameraTracked(@NonNull String id, boolean warm) throws CameraAccessException {
        OpenRequest request = new OpenRequest(warm ? warmDeviceCallback : deviceCallback, warm);
        if (warm) {
            warmOpenRequest = request;
        } else {
            mainOpenRequest = request;
        }
        try {
            cameraManager.openCamera(id, request, cameraHandler);
        } catch (CameraAccessException | RuntimeException e) {
            request.settle();
            if (warm ? warmOpenRequest == request : mainOpenRequest == request) {
                if (warm) warmOpenRequest = null; else mainOpenRequest = null;
            }
            throw e;
        }
    }

    private final class OpenRequest extends CameraDevice.StateCallback {
        private final CameraDevice.StateCallback delegate;
        private final boolean warm;
        private boolean settled;
        /** The delegate received the opened device and owns it from then on. */
        private boolean adopted;
        /** Any callback reached the delegate, so it also expects the device's onClosed. */
        private boolean delivered;

        OpenRequest(@NonNull CameraDevice.StateCallback delegate, boolean warm) {
            this.delegate = delegate;
            this.warm = warm;
            unsettledOpenRequests++;
        }

        void settle() {
            if (settled) return;
            settled = true;
            unsettledOpenRequests--;
            HandlerThread thread = quitWhenOpensSettle;
            if (unsettledOpenRequests <= 0 && thread != null) {
                quitWhenOpensSettle = null;
                diagnostics.log("camera open results settled after release; quitting thread");
                thread.quitSafely();
            }
        }

        private boolean isCurrent() {
            return !released && (warm ? warmOpenRequest : mainOpenRequest) == this;
        }

        private void detach() {
            if (warm ? warmOpenRequest == this : mainOpenRequest == this) {
                if (warm) warmOpenRequest = null; else mainOpenRequest = null;
            }
        }

        @Override
        public void onOpened(@NonNull CameraDevice device) {
            boolean current = isCurrent();
            detach();
            settle();
            if (!current) {
                diagnostics.log("stale camera open closed: id=" + device.getId()
                        + ", warm=" + warm + ", released=" + released);
                device.close();
                return;
            }
            adopted = true;
            delivered = true;
            ownedDevices.add(device);
            delegate.onOpened(device);
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice device) {
            boolean current = isCurrent();
            settle();
            if (released || !adopted && !current) {
                device.close();
                return;
            }
            detach();
            delivered = true;
            delegate.onDisconnected(device);
        }

        @Override
        public void onError(@NonNull CameraDevice device, int error) {
            boolean current = isCurrent();
            settle();
            if (released || !adopted && !current) {
                diagnostics.log("stale camera error ignored: id=" + device.getId()
                        + ", error=" + cameraErrorName(error) + ", warm=" + warm);
                device.close();
                return;
            }
            detach();
            delivered = true;
            delegate.onError(device, error);
        }

        @Override
        public void onClosed(@NonNull CameraDevice device) {
            // A device that failed before opening is still closed by the delegate and tracked in
            // closingDevices until this callback, so it is forwarded after any delivery.
            if (delivered && !released) delegate.onClosed(device);
        }
    }

    private void ensureThread() {
        if (cameraThread != null) return;
        cameraThread = new HandlerThread("RoundVideoCamera2");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private final Runnable applyZoomRunnable = this::applyZoomRequest;

    /**
     * Some HALs (Oppo) reject or crash on a zoom change while the other camera streams
     * concurrently, so the first zoom ends dual-active and is applied once the standby closed.
     */
    private void applyZoomRequest() {
        if (dualActiveMode && zoomProgress > 0f) {
            if (!active || switchingCamera || captureSession == null
                    || !activeDualSessionConfigured) {
                return;
            }
            disableDualActive("zoom requested", null, AfterClose.APPLY_REQUEST);
            return;
        }
        applyRepeatingRequest();
    }

    private final TextureView.SurfaceTextureListener previewListener =
            new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(
                        @NonNull SurfaceTexture surfaceTexture,
                        int width,
                        int height
                ) {
                    diagnostics.log("preview surface available: view=" + width + "x" + height);
                    maybeOpenCamera();
                }

                @Override
                public void onSurfaceTextureSizeChanged(
                        @NonNull SurfaceTexture surfaceTexture,
                        int width,
                        int height
                ) {
                    diagnostics.log("preview surface size changed: view=" + width + "x" + height);
                    updatePreviewTransform();
                }

                @Override
                public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                    diagnostics.log("preview surface destroyed: active=" + active);
                    if (active) {
                        reportError(new IllegalStateException("Preview SurfaceTexture was destroyed"));
                    }
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
                    if (awaitingSwitchPreviewFrame) {
                        awaitingSwitchPreviewFrame = false;
                        diagnostics.log("camera switch first preview frame: path="
                                + (dualActiveMode ? "DUAL_ACTIVE" : "SEQUENTIAL")
                                + ", totalElapsedMs=" + elapsedMs(cameraSwitchStartedNs));
                        callback.onCameraSwitchFirstFrame();
                    }
                    long now = SystemClock.elapsedRealtimeNanos();
                    long timestampNs = surfaceTexture.getTimestamp();
                    if (previewFpsStartedNs == 0L) {
                        previewFpsStartedNs = now;
                        diagnostics.log("preview frame delivery started: thread="
                                + Thread.currentThread().getName()
                                + ", view=" + previewView.getWidth() + "x" + previewView.getHeight()
                                + ", buffer=" + glPreviewBufferSize()
                                + ", attached=" + previewView.isAttachedToWindow()
                                + ", shown=" + previewView.isShown()
                                + ", alpha=" + previewView.getAlpha()
                                + ", hardwareAccelerated=" + previewView.isHardwareAccelerated()
                                + ", displayRefreshRate=" + (previewView.getDisplay() == null
                                ? "unknown" : previewView.getDisplay().getRefreshRate()));
                    }
                    if (previewLastCallbackNs != 0L) {
                        recordPreviewInterval(now - previewLastCallbackNs);
                    }
                    previewLastCallbackNs = now;
                    if (timestampNs > previewLastTimestampNs) {
                        if (previewTimestampFirstNs == 0L) previewTimestampFirstNs = timestampNs;
                        previewTimestampLastNs = timestampNs;
                        previewTimestampFrames++;
                    } else if (previewLastTimestampNs != 0L) {
                        previewTimestampNonMonotonic++;
                    }
                    previewLastTimestampNs = timestampNs;
                    previewFrames++;
                    long elapsedNs = now - previewFpsStartedNs;
                    if (elapsedNs >= FRAME_METRICS_PERIOD_NS) {
                        logPreviewFrameMetrics(now, elapsedNs);
                    }
                }
            };

    private void maybeOpenCamera() {
        Handler handler = cameraHandler;
        if (!active || handler == null || !previewView.isAvailable()) return;
        handler.post(this::openCameraIfReady);
    }

    @SuppressLint("MissingPermission")
    private void openCameraIfReady() {
        if (!active || stopping || isOpening() || cameraDevice != null) return;
        if (!closingDevices.isEmpty()) {
            afterClose = AfterClose.REOPEN;
            return;
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            reportError(new SecurityException("Camera permission is not granted"));
            return;
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            reportError(new SecurityException("Audio recording permission is not granted"));
            return;
        }
        try {
            switchSelectionStartedNs = SystemClock.elapsedRealtimeNanos();
            selectCameraAndSizes(requestedFacing);
            long selectionElapsedMs = elapsedMs(switchSelectionStartedNs);
            if (cameraDevice == null && recorder == null) {
                prepareDualActiveSupport();
            }
            SurfaceTexture previewTexture = previewView.getSurfaceTexture();
            if (previewTexture == null) return;
            configurePreviewBuffer(previewTexture);
            if (previewSurface == null) previewSurface = new Surface(previewTexture);
            if (recorder == null) {
                createRecordingPipelineWithFallback();
            } else if (glProcessor != null) {
                updateRecordingInput();
            }
            openStandbyCameraIfNeeded();
            cameraOpenRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("camera open requested: id=" + cameraId
                    + ", recording=" + recordingSize
                    + ", crop=" + sourceCropSize
                    + ", selectionElapsedMs=" + selectionElapsedMs
                    + ", dualActive=" + dualActiveMode);
            try {
                openCameraTracked(cameraId, false);
            } catch (CameraAccessException | RuntimeException e) {
                if (!rejectLensRoute(e)) throw e;
                postToCameraThread(this::openCameraIfReady);
            }
        } catch (Exception e) {
            reportCameraLoss(e);
        }
    }

    private void updateRecordingInput() {
        if (glProcessor == null) return;
        glProcessor.updateInputConfiguration(recordingSize, sourceCropSize, isCameraTimestampRealtime());
        if (!dualActiveMode && activeInputSecondary) {
            activeInputSecondary = false;
            glProcessor.setSecondaryInputActive(false);
        }
        recordingSurface = glProcessor.getCameraSurface();
        secondaryRecordingSurface = dualActiveMode ? glProcessor.getSecondaryCameraSurface() : null;
    }

    private boolean isOpening() {
        return mainOpenRequest != null;
    }

    private boolean isStandbyOpening() {
        return warmOpenRequest != null;
    }

    /**
     * The preview is always rendered by the GL processor from the single camera stream, so the
     * camera has one output in every mode and the preview shows exactly the recorded crop.
     */
    private void configurePreviewBuffer(@NonNull SurfaceTexture previewTexture) {
        int glPreviewSize = glPreviewBufferSize();
        previewTexture.setDefaultBufferSize(glPreviewSize, glPreviewSize);
    }

    /** Side of the square buffer the GL processor renders the preview into. */
    private int glPreviewBufferSize() {
        return Math.max(
                1,
                Math.min(
                        PREVIEW_SHORT_SIDE,
                        Math.min(previewView.getWidth(), previewView.getHeight())
                )
        );
    }

    private void createRecordingPipeline() throws IOException {
        // Keep one codec configuration across lenses and later segments. A 60-capable encoder
        // also writes 30 fps input at its original timestamps; it doesn't add missing frames.
        int rate = encoderFrameRate > 0 ? encoderFrameRate : requestedFrameRate.getValue();
        Surface encoderSurface;
        try {
            encoderSurface = prepareRecorder(rate);
        } catch (IOException | RuntimeException e) {
            if (encoderFrameRate != 0 || rate != 60) throw e;
            diagnostics.log("60 fps encoder unavailable: " + e);
            encoderFrameRate = 30;
            frontSelection = backSelection = null;
            applySelection(planSelection(selectedCamera.endpoint, selectedCamera.lens, selectedFacing));
            encoderSurface = prepareRecorder(30);
        }
        glProcessor = new RoundVideoGlProcessor(
                recordingSize,
                encoderSurface,
                previewSurface,
                dualActiveMode,
                outputSize,
                sourceCropSize,
                isCameraTimestampRealtime(),
                compositionEnabled,
                diagnostics,
                0,
                recorder,
                callback::onError
        );
        glProcessor.setFirstFrameListener(() -> {
            Handler handler = cameraHandler;
            if (handler != null) handler.post(this::startRecordingAfterFirstFrame);
        });
        appliedDisplayRotation = displayRotationDegrees();
        glProcessor.setDisplayRotation(appliedDisplayRotation);
        recordingSurface = glProcessor.start();
        if (dualActiveMode) {
            CameraSelection secondarySelection = selectionForFacing(
                    selectedFacing == RoundVideoSession.CameraFacing.FRONT
                            ? RoundVideoSession.CameraFacing.BACK
                            : RoundVideoSession.CameraFacing.FRONT
            );
            if (secondarySelection == null) {
                throw new IllegalStateException("Secondary camera selection is unavailable");
            }
            glProcessor.configureSecondaryInput(
                    secondarySelection.recordingSize,
                    secondarySelection.sourceCropSize,
                    isCameraTimestampRealtime(secondarySelection.endpoint.sensor)
            );
            secondaryRecordingSurface = glProcessor.getSecondaryCameraSurface();
        } else {
            secondaryRecordingSurface = null;
        }
    }

    private Surface prepareRecorder(int rate) throws IOException {
        recorder = new RoundVideoCodecRecorder(
                writer,
                timelineOffsetUs,
                outputSize,
                videoBitrate,
                rate,
                diagnostics,
                callback::onError,
                callback::onSegmentInterrupted
        );
        return recorder.prepare();
    }

    private void createRecordingPipelineWithFallback() throws IOException {
        try {
            createRecordingPipeline();
        } catch (IOException | RuntimeException e) {
            if (!dualActiveMode) throw e;
            diagnostics.log("camera dual-active fallback: reason=GL pipeline initialization failed"
                    + ", error=" + e);
            if (glProcessor != null) {
                glProcessor.stop();
                glProcessor = null;
            }
            if (recorder != null) {
                recorder.stop();
                recorder = null;
            }
            recordingSurface = null;
            secondaryRecordingSurface = null;
            dualActiveMode = false;
            dualPairSupported = false;
            dualDisabled = true;
            createRecordingPipeline();
        }
    }

    private void switchCameraIfNeeded(@NonNull RoundVideoSession.CameraFacing facing) {
        if (!active || stopping || switchingCamera || facing == activeFacing) return;
        switchingCamera = true;
        notifySwitchCompletion = true;
        torchEnabled = false;
        torchVerificationPending = false;
        zoomProgress = 0f;
        callback.onCameraSwitchStarted(facing);
        cameraSwitchStartedNs = SystemClock.elapsedRealtimeNanos();
        diagnostics.log("camera device switch started: from=" + activeFacing + ", to=" + facing);
        if (switchDualActiveCamera(facing)) {
            return;
        }
        if (dualActiveMode) {
            pendingWarmSwitchFacing = facing;
            diagnostics.log("camera switch path: waiting for DUAL_ACTIVE standby session");
            return;
        }
        if (glProcessor != null) glProcessor.beginCameraSwitch(activeFacing, facing);
        continueSequentialSwitch();
    }

    private void switchRearLensIfNeeded(float ratio) {
        if (!active || stopping || switchingCamera || notifySwitchCompletion || captureSession == null
                || logicalLensTimeout != null || awaitingSwitchPreviewFrame
                || activeFacing != RoundVideoSession.CameraFacing.BACK || rearLenses == null) return;
        Lens current = selectedCamera.lens;
        Lens next = rearLenses.atRatio(ratio);
        if (next == null || next == current) return;
        CameraSelection target = chooseRearSelection(next);
        if (target == null) {
            callback.onConfigured(cameraInfo(), false);
            return;
        }
        requestedRearLens = next;
        switchingCamera = true;
        notifySwitchCompletion = true;
        torchEnabled = false;
        torchVerificationPending = false;
        zoomProgress = 0f;
        cameraSwitchStartedNs = SystemClock.elapsedRealtimeNanos();
        callback.onCameraSwitchStarted(activeFacing);
        if (glProcessor != null) glProcessor.beginCameraSwitch(activeFacing, activeFacing);
        diagnostics.log("rear lens switch: from=" + current.ratio + ", to=" + next.ratio
                + ", route=" + target.endpoint.key());
        if (dualActiveMode || !closingDevices.isEmpty()) {
            closeAllAndReopen("rear lens requested", null);
        } else if (cameraDevice != null && target.id.equals(cameraDevice.getId())) {
            reconfigureOnOpenDevice(target);
        } else {
            continueSequentialSwitch();
        }
    }

    private void reconfigureOnOpenDevice(@NonNull CameraSelection target) {
        closeCaptureSession();
        applySelection(target);
        try {
            updateRecordingInput();
            createCaptureSession();
        } catch (RuntimeException e) {
            reportCameraLoss(e);
        }
    }

    private boolean switchDualActiveCamera(
            @NonNull RoundVideoSession.CameraFacing facing
    ) {
        if (!dualActiveMode
                || !activeDualSessionConfigured
                || !warmDualSessionConfigured
                || cameraDevice == null
                || warmCameraDevice == null
                || captureSession == null
                || warmCaptureSession == null
                || warmCameraSelection == null
                || warmCameraSelection.facing != facing
                || glProcessor == null) {
            return false;
        }

        CameraDevice previousDevice = cameraDevice;
        cameraDevice = warmCameraDevice;
        warmCameraDevice = previousDevice;

        CameraCaptureSession previousSession = captureSession;
        captureSession = warmCaptureSession;
        warmCaptureSession = previousSession;

        CaptureRequest.Builder previousBuilder = repeatingBuilder;
        repeatingBuilder = warmRepeatingBuilder;
        warmRepeatingBuilder = previousBuilder;

        Surface previousSurface = recordingSurface;
        recordingSurface = secondaryRecordingSurface;
        secondaryRecordingSurface = previousSurface;

        CameraSelection previousSelection = selectionForFacing(activeFacing);
        CameraSelection targetSelection = warmCameraSelection;
        warmCameraSelection = previousSelection;
        applySelection(targetSelection);
        activeFacing = facing;
        try {
            repeatingBuilder = createRepeatingRequestBuilder(
                    cameraDevice,
                    recordingSurface,
                    targetSelection,
                    true,
                    false
            );
            captureSession.setRepeatingRequest(
                    repeatingBuilder.build(),
                    captureCallback,
                    cameraHandler
            );
            if (warmCameraSelection != null) {
                warmRepeatingBuilder = createRepeatingRequestBuilder(
                        warmCameraDevice,
                        secondaryRecordingSurface,
                        warmCameraSelection,
                        false,
                        false
                );
                warmCaptureSession.setRepeatingRequest(
                        warmRepeatingBuilder.build(),
                        captureCallback,
                        cameraHandler
                );
            }
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException e) {
            fallbackFromDualMode("role switch request failed", e, false);
            return true;
        }
        activeInputSecondary = !activeInputSecondary;
        long switchStartedNs = cameraSwitchStartedNs;
        RoundVideoSession.CameraFacing switchedFacing = facing;
        glProcessor.setSecondaryInputActive(activeInputSecondary, () -> previewView.post(() -> {
            if (!active || activeFacing != switchedFacing) return;
            diagnostics.log("camera switch first preview frame: path=DUAL_ACTIVE"
                    + ", totalElapsedMs=" + elapsedMs(switchStartedNs));
            callback.onCameraSwitchFirstFrame();
        }));

        activeDualSessionConfigured = true;
        warmDualSessionConfigured = true;
        notifySwitchCompletion = false;
        switchingCamera = false;
        awaitingSwitchPreviewFrame = false;
        resetCaptureFpsMeasurement();

        diagnostics.log("camera switch path: DUAL_ACTIVE, activeId=" + cameraDevice.getId()
                + ", standbyId=" + warmCameraDevice.getId()
                + ", input=" + (activeInputSecondary ? 1 : 0)
                + ", elapsedMs=" + elapsedMs(cameraSwitchStartedNs));
        previewView.post(RoundVideoCameraController.this::updatePreviewTransform);
        callback.onConfigured(cameraInfo(), true);
        return true;
    }

    private void completePendingDualSwitchIfReady() {
        RoundVideoSession.CameraFacing pending = pendingWarmSwitchFacing;
        if (pending == null
                || !dualActiveMode
                || !activeDualSessionConfigured
                || !warmDualSessionConfigured) {
            return;
        }
        pendingWarmSwitchFacing = null;
        if (!switchDualActiveCamera(pending)) {
            switchingCamera = false;
            switchCameraIfNeeded(pending);
        }
    }

    private void continueSequentialSwitch() {
        pendingWarmSwitchFacing = null;
        diagnostics.log("camera switch path: sequential"
                + (dualPairSupported
                ? ", reason=standby session not ready"
                : ", reason=concurrent pair unavailable"));
        closeCaptureSession();
        if (cameraDevice != null) {
            CameraDevice device = cameraDevice;
            cameraDevice = null;
            cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
            closeDevice(device, AfterClose.REOPEN);
        } else if (!isOpening()) {
            switchingCamera = false;
            openCameraIfReady();
        }
        // Otherwise an open for the previous facing is in flight: its result arrives while
        // switchingCamera is set, is closed, and the target is opened after that.
    }

    /**
     * Issues the only close() the controller ever calls on a device it owns. The device stays
     * in {@link #closingDevices} until onClosed, so its late callbacks are ignored, and the
     * continuation runs once nothing is closing any more.
     */
    private void closeDevice(@NonNull CameraDevice device, @NonNull AfterClose action) {
        if (!closingDevices.contains(device)) closingDevices.add(device);
        if (action != AfterClose.NONE) afterClose = action;
        device.close();
    }

    private boolean isClosing(@NonNull CameraDevice device) {
        return closingDevices.contains(device);
    }

    private void onOwnedDeviceClosed(@NonNull CameraDevice device) {
        ownedDevices.remove(device);
        closingDevices.remove(device);
        if (device == cameraDevice) cameraDevice = null;
        if (device == warmCameraDevice) warmCameraDevice = null;
        diagnostics.log("camera device closed: id=" + device.getId()
                + ", owned=" + ownedDevices.size()
                + ", closing=" + closingDevices.size()
                + ", afterClose=" + afterClose
                + ", closeElapsedMs=" + elapsedMs(cameraCloseRequestedNs));
        if (!closingDevices.isEmpty()) return;
        AfterClose action = afterClose;
        afterClose = AfterClose.NONE;
        if (!active || stopping || action == AfterClose.NONE) return;
        switch (action) {
            case REOPEN:
                switchingCamera = false;
                openCameraIfReady();
                break;
            case RETRY_SESSION:
                if (cameraDevice != null && captureSession == null) {
                    diagnostics.log("retrying capture session after standby camera closed");
                    createCaptureSession();
                }
                break;
            case CONTINUE_SWITCH:
                diagnostics.log("continuing pending switch after DUAL_ACTIVE fallback");
                continueSequentialSwitch();
                break;
            case APPLY_REQUEST:
                applyRepeatingRequest();
                break;
            default:
                break;
        }
    }

    /** Closes every owned device and opens the requested camera again once all are gone. */
    private void closeAllAndReopen(@NonNull String reason, @Nullable Exception error) {
        dualDisabled = true;
        dualPairSupported = false;
        dualActiveMode = false;
        pendingWarmSwitchFacing = null;
        closeCaptureSession();
        closeWarmCaptureSession();
        cameraDevice = null;
        warmCameraDevice = null;
        warmCameraSelection = null;
        // Opens still in flight are superseded: their devices are closed when they arrive.
        mainOpenRequest = null;
        warmOpenRequest = null;
        diagnostics.log("camera recovery: reason=" + reason
                + ", target=" + requestedFacing
                + ", devices=" + ownedDevices.size()
                + ", switchElapsedMs=" + elapsedMs(cameraSwitchStartedNs)
                + (error == null ? "" : ", error=" + error));
        if (ownedDevices.isEmpty()) {
            switchingCamera = false;
            if (active && !stopping) openCameraIfReady();
            return;
        }
        cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
        for (CameraDevice device : new ArrayList<>(ownedDevices)) {
            closeDevice(device, AfterClose.REOPEN);
        }
    }

    private final CameraDevice.StateCallback deviceCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice device) {
            diagnostics.log("camera opened: id=" + device.getId()
                    + ", elapsedMs=" + elapsedMs(cameraOpenRequestedNs)
                    + (notifySwitchCompletion ? ", switchElapsedMs="
                    + elapsedMs(cameraSwitchStartedNs) : ""));
            if (!active || stopping || switchingCamera) {
                closeDevice(device, active && !stopping ? AfterClose.REOPEN : AfterClose.NONE);
                return;
            }
            cameraDevice = device;
            if (dualActiveMode) {
                if (isStandbyOpening() || warmCameraDevice == null) {
                    diagnostics.log("active camera opened; waiting for dual peer before sessions");
                } else {
                    createDualCaptureSessions();
                }
            } else {
                createCaptureSession();
            }
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice device) {
            diagnostics.log("camera disconnected: id=" + device.getId()
                    + ", closing=" + isClosing(device));
            if (isClosing(device)) {
                device.close();
                return;
            }
            if (device == warmCameraDevice) {
                handleStandbyDeviceFailure(device, "disconnected", null);
                return;
            }
            boolean unexpected = active && !stopping;
            if (cameraDevice == device) {
                closeCaptureSession();
                cameraDevice = null;
            }
            if (unexpected && rejectLensRoute(new IllegalStateException("Camera disconnected"))) {
                closeDevice(device, AfterClose.REOPEN);
                return;
            }
            closeDevice(device, AfterClose.NONE);
            if (unexpected) {
                reportCameraLoss(new IllegalStateException("Camera device disconnected"));
            }
        }

        @Override
        public void onError(@NonNull CameraDevice device, int error) {
            diagnostics.log("camera error: id=" + device.getId()
                    + ", error=" + cameraErrorName(error) + " (" + error + ")"
                    + ", closing=" + isClosing(device));
            if (isClosing(device)) {
                device.close();
                return;
            }
            if (device == warmCameraDevice) {
                handleStandbyDeviceFailure(
                        device,
                        "error=" + cameraErrorName(error) + " (" + error + ")",
                        null
                );
                return;
            }
            boolean opened = cameraDevice == device;
            if (opened) {
                closeCaptureSession();
                cameraDevice = null;
            }
            IllegalStateException failure = new IllegalStateException("Camera device error: "
                    + cameraErrorName(error) + " (" + error + ")");
            if (active && !stopping && (opened && error == ERROR_CAMERA_DEVICE && rejectFastRoute(failure)
                    || rejectLensRoute(failure))) {
                closeDevice(device, AfterClose.REOPEN);
                return;
            }
            closeDevice(device, AfterClose.NONE);
            if (active && !stopping) reportCameraLoss(failure);
        }

        @Override
        public void onClosed(@NonNull CameraDevice device) {
            onOwnedDeviceClosed(device);
        }
    };

    /** Callback of the standby camera opened for dual-active; roles may swap after a switch. */
    private final CameraDevice.StateCallback warmDeviceCallback =
            new CameraDevice.StateCallback() {
                @Override
                public void onOpened(@NonNull CameraDevice device) {
                    if (!active || stopping || !dualActiveMode
                            || warmCameraSelection == null
                            || !device.getId().equals(warmCameraSelection.id)) {
                        diagnostics.log("stale warm camera open ignored: id=" + device.getId());
                        closeDevice(device, AfterClose.NONE);
                        return;
                    }
                    warmCameraDevice = device;
                    diagnostics.log("warm camera opened: id=" + device.getId()
                            + ", facing=" + warmCameraSelection.facing
                            + ", elapsedMs=" + elapsedMs(warmCameraOpenRequestedNs));
                    if (cameraDevice != null && captureSession == null && !switchingCamera) {
                        diagnostics.log("both camera devices opened; configuring dual sessions");
                        createDualCaptureSessions();
                    }
                }

                @Override
                public void onDisconnected(@NonNull CameraDevice device) {
                    diagnostics.log("warm camera disconnected: id=" + device.getId()
                            + ", closing=" + isClosing(device));
                    if (isClosing(device)) {
                        device.close();
                        return;
                    }
                    handleStandbyDeviceFailure(device, "disconnected", null);
                }

                @Override
                public void onError(@NonNull CameraDevice device, int error) {
                    diagnostics.log("warm camera error: id=" + device.getId()
                            + ", error=" + cameraErrorName(error) + " (" + error + ")"
                            + ", closing=" + isClosing(device));
                    if (isClosing(device)) {
                        device.close();
                        return;
                    }
                    handleStandbyDeviceFailure(
                            device,
                            "error=" + cameraErrorName(error) + " (" + error + ")",
                            new IllegalStateException("Warm camera device error: "
                                    + cameraErrorName(error) + " (" + error + ")")
                    );
                }

                @Override
                public void onClosed(@NonNull CameraDevice device) {
                    onOwnedDeviceClosed(device);
                }
            };

    private void openStandbyCameraIfNeeded() {
        if (!dualActiveMode || dualDisabled
                || isStandbyOpening() || warmCameraDevice != null) {
            return;
        }
        CameraSelection selection = selectionForFacing(
                selectedFacing == RoundVideoSession.CameraFacing.FRONT
                        ? RoundVideoSession.CameraFacing.BACK
                        : RoundVideoSession.CameraFacing.FRONT
        );
        if (selection == null) return;
        try {
            warmCameraSelection = selection;
            warmCameraOpenRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("warm camera open requested: id=" + selection.id
                    + ", facing=" + selection.facing);
            openCameraTracked(selection.id, true);
        } catch (Exception e) {
            disableDualActive("standby open request failed", e);
        }
    }

    /**
     * A device opened as the standby failed. If it has become the active device through a
     * dual role switch the active segment is lost; otherwise dual-active ends and the session
     * continues on the active device alone.
     */
    private void handleStandbyDeviceFailure(
            @NonNull CameraDevice device,
            @NonNull String reason,
            @Nullable Exception error
    ) {
        if (device == cameraDevice) {
            closeCaptureSession();
            cameraDevice = null;
            closeDevice(device, AfterClose.NONE);
            reportCameraLoss(error != null
                    ? error
                    : new IllegalStateException("Active camera " + reason));
            return;
        }
        if (device == warmCameraDevice) warmCameraDevice = null;
        if (!dualActiveMode) {
            closeDevice(device, AfterClose.NONE);
            return;
        }
        diagnostics.log("camera dual-active fallback: reason=standby device " + reason
                + (error == null ? "" : ", error=" + error));
        dualActiveMode = false;
        dualPairSupported = false;
        dualDisabled = true;
        warmCameraSelection = null;
        closeWarmCaptureSession();
        boolean retrySession = active
                && cameraDevice != null
                && captureSession == null
                && !switchingCamera;
        boolean continueSwitch = switchingCamera && pendingWarmSwitchFacing != null;
        closeDevice(
                device,
                retrySession
                        ? AfterClose.RETRY_SESSION
                        : continueSwitch ? AfterClose.CONTINUE_SWITCH : AfterClose.NONE
        );
    }

    private void disableDualActive(@NonNull String reason, @Nullable Exception error) {
        disableDualActive(reason, error, AfterClose.NONE);
    }

    private void disableDualActive(
            @NonNull String reason,
            @Nullable Exception error,
            @NonNull AfterClose afterStandbyClose
    ) {
        dualDisabled = true;
        dualPairSupported = false;
        dualActiveMode = false;
        diagnostics.log("camera dual-active disabled: reason=" + reason
                + (error == null ? "" : ", error=" + error));
        closeWarmCaptureSession();
        CameraDevice warm = warmCameraDevice;
        warmCameraDevice = null;
        warmCameraSelection = null;
        // A standby open still in flight is superseded and closed on arrival.
        warmOpenRequest = null;
        if (warm != null && warm != cameraDevice) {
            closeDevice(warm, afterStandbyClose);
        } else if (afterStandbyClose == AfterClose.APPLY_REQUEST) {
            applyRepeatingRequest();
        }
    }

    private void createDualCaptureSessions() {
        CameraDevice activeDevice = cameraDevice;
        CameraDevice standbyDevice = warmCameraDevice;
        if (!dualActiveMode
                || activeDevice == null
                || standbyDevice == null
                || recordingSurface == null
                || secondaryRecordingSurface == null
                || captureSession != null
                || warmCaptureSession != null) {
            return;
        }
        activeDualSessionConfigured = false;
        warmDualSessionConfigured = false;
        try {
            captureSessionRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("dual capture sessions requested: activeId="
                    + activeDevice.getId() + ", standbyId=" + standbyDevice.getId()
                    + ", input=" + recordingSize + ", fpsRange=" + activeFpsRange);
            activeDevice.createCaptureSession(
                    Arrays.asList(recordingSurface),
                    newSessionCallback(++captureSessionGeneration),
                    cameraHandler
            );
            standbyDevice.createCaptureSession(
                    Arrays.asList(secondaryRecordingSurface),
                    warmSessionCallback,
                    cameraHandler
            );
        } catch (CameraAccessException | IllegalArgumentException e) {
            fallbackFromDualMode("session request failed", e, false);
        }
    }

    private final CameraCaptureSession.StateCallback warmSessionCallback =
            new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    if (!active || !dualActiveMode || warmCameraDevice == null
                            || session.getDevice() != warmCameraDevice
                            || secondaryRecordingSurface == null
                            || warmCameraSelection == null) {
                        diagnostics.log("stale standby capture session ignored: id="
                                + session.getDevice().getId());
                        session.close();
                        return;
                    }
                    try {
                        warmCaptureSession = session;
                        warmRepeatingBuilder = createRepeatingRequestBuilder(
                                warmCameraDevice,
                                secondaryRecordingSurface,
                                warmCameraSelection,
                                false,
                                true
                        );
                        session.setRepeatingRequest(
                                warmRepeatingBuilder.build(),
                                captureCallback,
                                cameraHandler
                        );
                        warmDualSessionConfigured = true;
                        diagnostics.log("standby capture session configured: id="
                                + session.getDevice().getId()
                                + ", elapsedMs=" + elapsedMs(captureSessionRequestedNs));
                        completePendingDualSwitchIfReady();
                    } catch (Exception e) {
                        fallbackFromDualMode("standby request submission failed", e, true);
                    }
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    session.close();
                    if (!dualActiveMode || warmCameraDevice == null
                            || session.getDevice() != warmCameraDevice) {
                        return;
                    }
                    fallbackFromDualMode("standby session configuration failed", null, true);
                }

                @Override
                public void onClosed(@NonNull CameraCaptureSession session) {
                    if (warmCaptureSession == session) {
                        warmCaptureSession = null;
                        warmRepeatingBuilder = null;
                        warmDualSessionConfigured = false;
                    }
                }
            };

    private void fallbackFromDualMode(
            @NonNull String reason,
            @Nullable Exception error,
            boolean keepActiveSession
    ) {
        if (!dualActiveMode) return;
        diagnostics.log("camera dual-active fallback: reason=" + reason
                + ", keepActive=" + keepActiveSession
                + (error == null ? "" : ", error=" + error));
        dualActiveMode = false;
        dualPairSupported = false;
        dualDisabled = true;
        activeDualSessionConfigured = false;
        warmDualSessionConfigured = false;
        if (!keepActiveSession || captureSession == null) {
            closeAllAndReopen("DUAL_ACTIVE " + reason, error);
            return;
        }
        closeWarmCaptureSession();
        CameraDevice standby = warmCameraDevice;
        warmCameraDevice = null;
        warmCameraSelection = null;
        boolean continueSwitch = switchingCamera && pendingWarmSwitchFacing != null;
        if (standby != null) {
            closeDevice(
                    standby,
                    continueSwitch ? AfterClose.CONTINUE_SWITCH : AfterClose.NONE
            );
        } else if (continueSwitch) {
            continueSequentialSwitch();
        }
    }

    private void createCaptureSession() {
        CameraDevice device = cameraDevice;
        if (device == null || previewSurface == null || recordingSurface == null) return;
        Endpoint endpoint = selectedCamera.endpoint;
        try {
            captureSessionRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("capture session requested: route=" + endpoint.key()
                    + ", recording=" + recordingSize
                    + ", fpsRange=" + activeFpsRange);
            CameraCaptureSession.StateCallback callback = newSessionCallback(++captureSessionGeneration);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && (endpoint.physicalId != null || endpoint.usesLogicalZoom()
                    || activeFrameRate == RoundVideoSession.FrameRate.FPS_60)) {
                OutputConfiguration output = new OutputConfiguration(recordingSurface);
                if (endpoint.physicalId != null) output.setPhysicalCameraId(endpoint.physicalId);
                Handler handler = cameraHandler;
                SessionConfiguration configuration = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                        Collections.singletonList(output), handler::post, callback);
                // Set the AE range when configuring the stream as well as in the repeating request.
                // Otherwise some HALs bring up a 30 fps sensor mode and never leave it.
                boolean setFastRange = activeFrameRate == RoundVideoSession.FrameRate.FPS_60 && !selectedCamera.physicalFpsKey;
                List<CaptureRequest.Key<?>> sessionKeys = endpoint.usesLogicalZoom()
                        ? endpoint.device.getAvailableSessionKeys() : null;
                boolean setLensZoom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && sessionKeys != null
                        && sessionKeys.contains(CaptureRequest.CONTROL_ZOOM_RATIO);
                if (setFastRange || setLensZoom) {
                    CaptureRequest.Builder params = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                    if (setFastRange) params.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, activeFpsRange);
                    if (setLensZoom) applyZoom(params);
                    disableVideoStabilization(params, endpoint.device);
                    configuration.setSessionParameters(params.build());
                }
                device.createCaptureSession(configuration);
            } else {
                device.createCaptureSession(Collections.singletonList(recordingSurface), callback, cameraHandler);
            }
        } catch (CameraAccessException | RuntimeException e) {
            handleSessionFailure("capture session creation rejected", e);
        }
    }

    private CameraCaptureSession.StateCallback newSessionCallback(int generation) {
        return new CameraCaptureSession.StateCallback() {
                private boolean isCurrent(@NonNull CameraCaptureSession session) {
                    return active && !stopping && generation == captureSessionGeneration
                            && session.getDevice() == cameraDevice;
                }

                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    if (!isCurrent(session)) {
                        diagnostics.log("stale capture session ignored: deviceId="
                                + session.getDevice().getId());
                        session.close();
                        return;
                    }
                     captureSession = session;
                     try {
                         repeatingBuilder = createRepeatingRequestBuilder(true);
                         if (selectedCamera.endpoint.usesLogicalZoom()) {
                             if (glProcessor != null) glProcessor.awaitCameraSession();
                             watchForLogicalLens(session);
                         }
                         submitRepeatingRequest();
                         activeFacing = selectedFacing;
                         if (logicalLensTimeout == null) publishConfiguredSession(session);
                    } catch (Exception e) {
                        handleSessionFailure("active request submission failed", e);
                    }
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    session.close();
                    if (!isCurrent(session)) {
                        diagnostics.log("stale capture session configuration failure ignored: id="
                                + session.getDevice().getId());
                        return;
                    }
                    handleSessionFailure("capture session configuration failed", null);
                }

                @Override
                public void onClosed(@NonNull CameraCaptureSession session) {
                    if (captureSession != session) return;
                     cancelSessionTimeouts();
                    captureSession = null;
                    repeatingBuilder = null;
                    torchVerificationPending = false;
                    diagnostics.log("capture session closed");
                }
            };
    }

    private void publishConfiguredSession(@NonNull CameraCaptureSession session) {
        boolean pendingDualSwitch = dualActiveMode && pendingWarmSwitchFacing != null;
        boolean wasSwitch = notifySwitchCompletion && !pendingDualSwitch;
        if (dualActiveMode) activeDualSessionConfigured = true;
        if (!pendingDualSwitch) notifySwitchCompletion = false;
        if (wasSwitch) switchingCamera = false;
        awaitingSwitchPreviewFrame |= wasSwitch;
        watchForFirstFrame(session);
        diagnostics.log("capture session configured: facing=" + activeFacing
                + ", route=" + selectedCamera.endpoint.key()
                + ", fpsRange=" + activeFpsRange
                + ", elapsedMs=" + elapsedMs(captureSessionRequestedNs)
                + ", segmentElapsedMs=" + elapsedMs(segmentStartedNs)
                + (wasSwitch ? ", switchPath=SEQUENTIAL, switchElapsedMs=" + elapsedMs(cameraSwitchStartedNs) : ""));
        previewView.post(this::updatePreviewTransform);
        callback.onConfigured(cameraInfo(), wasSwitch);
        if (glProcessor != null) {
            glProcessor.onCameraSessionConfigured(() -> postToCameraThread(() -> {
                if (captureSession == session) cancelFirstFrameTimeout();
            }));
        }
        if (pendingDualSwitch) {
            completePendingDualSwitchIfReady();
        } else if (requestedFacing != activeFacing) {
            switchCameraIfNeeded(requestedFacing);
        }
    }

    private void watchForLogicalLens(@NonNull CameraCaptureSession session) {
        logicalLensTimeout = () -> {
            logicalLensTimeout = null;
            if (captureSession == session) handleSessionFailure(
                    "HAL did not select rear lens " + selectedCamera.endpoint.key(), null);
        };
        cameraHandler.postDelayed(logicalLensTimeout, CAMERA_FIRST_FRAME_TIMEOUT_MS);
    }

    private void cancelSessionTimeouts() {
        cancelFirstFrameTimeout();
        if (logicalLensTimeout != null) {
            if (cameraHandler != null) cameraHandler.removeCallbacks(logicalLensTimeout);
            logicalLensTimeout = null;
        }
    }

    private void watchForFirstFrame(@NonNull CameraCaptureSession session) {
        Handler handler = cameraHandler;
        if (handler == null || dualActiveMode) return;
        cancelFirstFrameTimeout();
        firstFrameTimeout = () -> {
            firstFrameTimeout = null;
            if (captureSession == session) handleSessionFailure("no camera output frames", null);
        };
        handler.postDelayed(firstFrameTimeout, CAMERA_FIRST_FRAME_TIMEOUT_MS);
    }

    private void cancelFirstFrameTimeout() {
        if (firstFrameTimeout == null) return;
        Handler handler = cameraHandler;
        if (handler != null) handler.removeCallbacks(firstFrameTimeout);
        firstFrameTimeout = null;
    }

    private void startRecordingAfterFirstFrame() {
        if (!active || captureSession == null || recorder == null || recorder.isStarted()) return;
        try {
            RoundVideoCodecRecorder currentRecorder = recorder;
            commonStartRecorder = currentRecorder;
            Handler handler = cameraHandler;
            if (handler != null) {
                handler.removeCallbacks(commonStartTimeoutRunnable);
                handler.postDelayed(commonStartTimeoutRunnable, COMMON_START_TIMEOUT_MS);
            }
            currentRecorder.startRecording(
                    () -> postToCameraThread(
                            () -> startVideoAfterAudioReady(currentRecorder)
                    ),
                    () -> postToCameraThread(
                            () -> announceRecordingStarted(currentRecorder)
                    )
            );
            diagnostics.log("first camera frame received; audio startup requested: segmentElapsedMs="
                    + elapsedMs(segmentStartedNs));
        } catch (RuntimeException e) {
            cancelCommonStartWait();
            reportError(e);
        }
    }

    private void startVideoAfterAudioReady(
            @NonNull RoundVideoCodecRecorder expectedRecorder
    ) {
        if (!active || stopping || recorder != expectedRecorder || glProcessor == null) {
            return;
        }
        try {
            glProcessor.startRecording(expectedRecorder.getTimeOriginNs());
            diagnostics.log("common A/V start armed; waiting for next camera frame: segmentElapsedMs="
                    + elapsedMs(segmentStartedNs));
        } catch (RuntimeException e) {
            cancelCommonStartWait();
            reportError(e);
        }
    }

    private void announceRecordingStarted(
            @NonNull RoundVideoCodecRecorder expectedRecorder
    ) {
        if (!active || stopping || recorder != expectedRecorder) return;
        cancelCommonStartWait();
        if (encoderFrameRate == 0) encoderFrameRate = expectedRecorder.getVideoFrameRate();
        diagnostics.log("common A/V start completed: segmentElapsedMs="
                + elapsedMs(segmentStartedNs));
        callback.onRecordingStarted();
    }

    private void postToCameraThread(@NonNull Runnable runnable) {
        Handler handler = cameraHandler;
        if (handler != null) handler.post(runnable);
    }

    private void cancelCommonStartWait() {
        Handler handler = cameraHandler;
        if (handler != null) handler.removeCallbacks(commonStartTimeoutRunnable);
        commonStartRecorder = null;
    }

    private void applyRepeatingRequest() {
        CameraCaptureSession session = captureSession;
        if (!active || stopping || session == null || cameraDevice == null) return;
        try {
            repeatingBuilder = createRepeatingRequestBuilder(false);
            submitRepeatingRequest();
        } catch (IllegalStateException e) {
            if (dualActiveMode) {
                fallbackFromDualMode("active repeating request rejected", e, false);
            } else {
                recoverFromClosedCamera(session, e);
            }
        } catch (CameraAccessException | IllegalArgumentException e) {
            handleSessionFailure("active repeating request failed", e);
        }
    }

    private void recoverFromClosedCamera(
            @NonNull CameraCaptureSession session,
            @NonNull IllegalStateException error
    ) {
        if (!active || stopping || session != captureSession) {
            diagnostics.log("stale repeating request rejection ignored: " + error.getMessage());
            return;
        }

        diagnostics.log("repeating request rejected by closed camera; reopening device: "
                + error.getMessage());
        closeCaptureSession();
        CameraDevice device = cameraDevice;
        cameraDevice = null;
        if (device != null) {
            cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
            closeDevice(device, AfterClose.REOPEN);
        } else {
            openCameraIfReady();
        }
    }

    @NonNull
    private CaptureRequest.Builder createRepeatingRequestBuilder(boolean logConfiguration)
            throws CameraAccessException {
        CameraDevice device = cameraDevice;
        if (device == null || recordingSurface == null) {
            throw new IllegalStateException("Camera request surfaces are unavailable");
        }
        CameraSelection selection = captureSelection();
        return createRepeatingRequestBuilder(
                device,
                recordingSurface,
                selection,
                true,
                logConfiguration
        );
    }

    @NonNull
    private CaptureRequest.Builder createRepeatingRequestBuilder(
            @NonNull CameraDevice device,
            @NonNull Surface cameraInputSurface,
            @NonNull CameraSelection selection,
            boolean activeControls,
            boolean logConfiguration
    ) throws CameraAccessException {
        Endpoint endpoint = selection.endpoint;
        CaptureRequest.Builder builder = selection.physicalFpsKey && selection.fpsRange != null
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD, Collections.singleton(endpoint.physicalId))
                : device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
        builder.addTarget(cameraInputSurface);
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
        builder.set(
                CaptureRequest.CONTROL_CAPTURE_INTENT,
                CaptureRequest.CONTROL_CAPTURE_INTENT_VIDEO_RECORD
        );
        setContinuousVideoAf(builder, selection.characteristics);
        if (selection.fpsRange != null) {
            if (selection.physicalFpsKey && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setPhysicalCameraKey(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                        selection.fpsRange, endpoint.physicalId);
            } else {
                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, selection.fpsRange);
            }
            if (logConfiguration) {
                diagnostics.log("capture FPS range selected: " + selection.fpsRange
                        + ", cameraId=" + selection.id
                        + ", active=" + activeControls);
            }
        }
        if (selection.frameRate == RoundVideoSession.FrameRate.FPS_60
                || endpoint.physicalId != null || endpoint.usesLogicalZoom()) {
            disableVideoStabilization(builder, selection.characteristics);
        } else if (app.exteraless.chats.ChatsConfig.cameraStabilization.Bool()) {
            applyRecordingStabilization(builder, selection.characteristics);
        }
        if (activeControls) {
            applyZoom(builder);
            applyTorch(builder);
        } else {
            int[] aeModes = selection.characteristics.get(
                    CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES
            );
            if (contains(aeModes, CaptureRequest.CONTROL_AE_MODE_ON)) {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            }
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
        }
        requestGeneration++;
        builder.setTag(requestGeneration);
        if (torchVerificationPending) torchVerificationGeneration = requestGeneration;
        return builder;
    }

    private void submitRepeatingRequest() throws CameraAccessException {
        CameraCaptureSession session = captureSession;
        CaptureRequest.Builder builder = repeatingBuilder;
        if (session == null || builder == null) return;
        CaptureRequest request = builder.build();
        session.setRepeatingRequest(request, captureCallback, cameraHandler);
    }

    private final CameraCaptureSession.CaptureCallback captureCallback =
            new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureCompleted(
                        @NonNull CameraCaptureSession session,
                        @NonNull CaptureRequest request,
                        @NonNull TotalCaptureResult result
                ) {
                    if (session != captureSession) return;
                    String physicalId = null;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && activeFacing == RoundVideoSession.CameraFacing.BACK) {
                        physicalId = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
                        if (physicalId != null && !Objects.equals(reportedPhysicalId, physicalId)) {
                            reportedPhysicalId = physicalId;
                            diagnostics.log("logical camera active physical id=" + physicalId + ", deviceId=" + cameraId);
                        }
                    }
                    if (logicalLensTimeout != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Endpoint endpoint = selectedCamera.endpoint;
                        if (!endpoint.matchesLogicalResult(physicalId, result.get(CaptureResult.LENS_FOCAL_LENGTH),
                                result.get(CaptureResult.CONTROL_ZOOM_RATIO))) return;
                        cameraHandler.removeCallbacks(logicalLensTimeout);
                        logicalLensTimeout = null;
                        diagnostics.log("rear lens selected: route=" + endpoint.key() + ", physicalId=" + physicalId);
                        publishConfiguredSession(session);
                        if (session != captureSession) return;
                    }
                    verifyTorchResult(request, result);
                    Long timestampNs = result.get(CaptureResult.SENSOR_TIMESTAMP);
                    if (timestampNs == null || timestampNs <= captureFpsLastTimestampNs) return;
                    long callbackNs = SystemClock.elapsedRealtimeNanos();
                    if (captureFpsFirstTimestampNs == 0L) {
                        captureFpsFirstTimestampNs = timestampNs;
                        captureFrames = 1L;
                    } else {
                        recordCaptureSensorInterval(timestampNs - captureFpsLastTimestampNs);
                        captureFrames++;
                    }
                    if (captureLastCallbackNs != 0L) {
                        long callbackIntervalNs = callbackNs - captureLastCallbackNs;
                        captureCallbackIntervalCount++;
                        captureCallbackIntervalTotalNs += callbackIntervalNs;
                        captureCallbackIntervalMaximumNs = Math.max(
                                captureCallbackIntervalMaximumNs,
                                callbackIntervalNs
                        );
                    }
                    captureLastCallbackNs = callbackNs;
                    captureFpsLastTimestampNs = timestampNs;
                    long durationNs = timestampNs - captureFpsFirstTimestampNs;
                    if (durationNs < 3_000_000_000L) return;
                    float measuredFps = (captureFrames - 1L) * 1_000_000_000f / durationNs;
                    int expectedFps = activeFrameRate == null
                            ? 0
                            : activeFrameRate.getValue();
                    diagnostics.log("camera capture rate: measuredFps=" + measuredFps
                            + ", requestedFps=" + requestedFrameRate.getValue()
                            + ", activeFps=" + (expectedFps == 0 ? "unknown" : expectedFps)
                            + ", targetMet=" + (expectedFps == 0
                            || measuredFps >= expectedFps * 0.85f)
                            + ", fpsRange=" + activeFpsRange
                            + ", sensorIntervalMs={avg="
                            + averageMs(captureSensorIntervalTotalNs, captureSensorIntervalCount)
                            + ", min=" + nanosToMs(captureSensorIntervalMinimumNs)
                            + ", max=" + nanosToMs(captureSensorIntervalMaximumNs)
                            + ", jitter=" + standardDeviationMs(
                            captureSensorIntervalTotalNs,
                            captureSensorIntervalSquaredTotalNs,
                            captureSensorIntervalCount)
                            + "}, sensorGaps={over50ms=" + captureSensorGapsOver50Ms
                            + ", over100ms=" + captureSensorGapsOver100Ms
                            + "}, callbackIntervalMs={avg="
                            + averageMs(captureCallbackIntervalTotalNs, captureCallbackIntervalCount)
                            + ", max=" + nanosToMs(captureCallbackIntervalMaximumNs) + "}");
                    resetCaptureFpsMeasurement();
                    captureFpsFirstTimestampNs = timestampNs;
                    captureFpsLastTimestampNs = timestampNs;
                    captureFrames = 1L;
                    captureLastCallbackNs = callbackNs;
                }
            };

    private void verifyTorchResult(
            @NonNull CaptureRequest request,
            @NonNull TotalCaptureResult result
    ) {
        if (!torchVerificationPending) return;
        Object tag = request.getTag();
        if (!(tag instanceof Integer) || (Integer) tag != torchVerificationGeneration) return;
        torchVerificationFrames++;
        Integer resultMode = result.get(CaptureResult.FLASH_MODE);
        Integer flashState = result.get(CaptureResult.FLASH_STATE);
        boolean modeMatches = torchEnabled
                ? resultMode != null && resultMode == CaptureResult.FLASH_MODE_TORCH
                : resultMode == null || resultMode == CaptureResult.FLASH_MODE_OFF;
        boolean stateMatches = !torchEnabled
                || flashState == null
                || flashState == CaptureResult.FLASH_STATE_FIRED
                || flashState == CaptureResult.FLASH_STATE_PARTIAL;
        if (modeMatches && stateMatches) {
            diagnostics.log("torch result confirmed: enabled=" + torchEnabled
                    + ", resultMode=" + resultMode
                    + ", flashState=" + flashState
                    + ", frames=" + torchVerificationFrames
                    + ", retries=" + torchVerificationRetries);
            torchVerificationPending = false;
            return;
        }
        if (torchVerificationFrames == TORCH_VERIFICATION_RETRY_FRAME
                && torchVerificationRetries == 0) {
            torchVerificationRetries++;
            torchVerificationFrames = 0;
            diagnostics.log("torch result not applied; rebuilding request: enabled="
                    + torchEnabled
                    + ", resultMode=" + resultMode
                    + ", flashState=" + flashState);
            applyRepeatingRequest();
        } else if (torchVerificationFrames >= TORCH_VERIFICATION_FAILURE_FRAME) {
            diagnostics.log("torch result failed: enabled=" + torchEnabled
                    + ", resultMode=" + resultMode
                    + ", flashState=" + flashState
                    + ", retries=" + torchVerificationRetries);
            torchVerificationPending = false;
        }
    }

    private void recordPreviewInterval(long intervalNs) {
        previewIntervalCount++;
        previewIntervalTotalNs += intervalNs;
        previewIntervalSquaredTotalNs += (double) intervalNs * intervalNs;
        if (previewIntervalMinimumNs == 0L || intervalNs < previewIntervalMinimumNs) {
            previewIntervalMinimumNs = intervalNs;
        }
        previewIntervalMaximumNs = Math.max(previewIntervalMaximumNs, intervalNs);
        if (intervalNs > FRAME_GAP_WARNING_NS) previewGapsOver50Ms++;
        if (intervalNs > FRAME_GAP_SEVERE_NS) previewGapsOver100Ms++;
    }

    private void logPreviewFrameMetrics(long nowNs, long elapsedNs) {
        long timestampDurationNs = previewTimestampLastNs - previewTimestampFirstNs;
        float timestampFps = timestampDurationNs > 0L && previewTimestampFrames > 1L
                ? (previewTimestampFrames - 1L) * 1_000_000_000f / timestampDurationNs
                : 0f;
        diagnostics.log("preview frame delivery: callbackFps="
                + previewFrames * 1_000_000_000f / elapsedNs
                + ", timestampFps=" + timestampFps
                + ", callbackIntervalMs={avg="
                + averageMs(previewIntervalTotalNs, previewIntervalCount)
                + ", min=" + nanosToMs(previewIntervalMinimumNs)
                + ", max=" + nanosToMs(previewIntervalMaximumNs)
                + ", jitter=" + standardDeviationMs(
                previewIntervalTotalNs,
                previewIntervalSquaredTotalNs,
                previewIntervalCount)
                + "}, gaps={over50ms=" + previewGapsOver50Ms
                + ", over100ms=" + previewGapsOver100Ms
                + "}, nonMonotonicTimestamps=" + previewTimestampNonMonotonic
                + ", viewState={shown=" + previewView.isShown()
                + ", alpha=" + previewView.getAlpha()
                + ", windowVisibility=" + previewView.getWindowVisibility() + "}");
        resetPreviewFrameMetrics();
        previewFpsStartedNs = nowNs;
    }

    private void recordCaptureSensorInterval(long intervalNs) {
        captureSensorIntervalCount++;
        captureSensorIntervalTotalNs += intervalNs;
        captureSensorIntervalSquaredTotalNs += (double) intervalNs * intervalNs;
        if (captureSensorIntervalMinimumNs == 0L
                || intervalNs < captureSensorIntervalMinimumNs) {
            captureSensorIntervalMinimumNs = intervalNs;
        }
        captureSensorIntervalMaximumNs = Math.max(captureSensorIntervalMaximumNs, intervalNs);
        if (intervalNs > FRAME_GAP_WARNING_NS) captureSensorGapsOver50Ms++;
        if (intervalNs > FRAME_GAP_SEVERE_NS) captureSensorGapsOver100Ms++;
    }

    private void resetPreviewFrameMetrics() {
        previewFpsStartedNs = 0L;
        previewFrames = 0L;
        previewLastCallbackNs = 0L;
        previewLastTimestampNs = 0L;
        previewIntervalCount = 0L;
        previewIntervalTotalNs = 0L;
        previewIntervalSquaredTotalNs = 0d;
        previewIntervalMinimumNs = 0L;
        previewIntervalMaximumNs = 0L;
        previewGapsOver50Ms = 0L;
        previewGapsOver100Ms = 0L;
        previewTimestampFrames = 0L;
        previewTimestampFirstNs = 0L;
        previewTimestampLastNs = 0L;
        previewTimestampNonMonotonic = 0L;
    }

    private void applyZoom(@NonNull CaptureRequest.Builder builder) {
        // Zoom is applied only after dual-active ended, see applyZoomRequest().
        Endpoint endpoint = selectedCamera.endpoint;
        // A pinned stream already shows the chosen lens at its own 1x. A logical zoom request
        // here would crop the physical output rather than selecting a different sensor.
        if (endpoint.physicalId != null) return;
        float ratio = endpoint.zoomRatio * (dualActiveMode ? 1f : 1f + zoomProgress * (maximumZoomRatio - 1f));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Range<Float> range = characteristics == null
                    ? null
                    : characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if (range != null) {
                // The crop region is relative to the chosen zoom ratio, not a second zoom.
                Rect array = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                if (array != null) builder.set(CaptureRequest.SCALER_CROP_REGION, array);
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clamp(ratio, range.getLower(), range.getUpper()));
                return;
            }
        }
        Rect activeArray = characteristics == null
                ? null
                : characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (activeArray == null) return;
        int cropWidth = Math.max(1, Math.round(activeArray.width() / ratio));
        int cropHeight = Math.max(1, Math.round(activeArray.height() / ratio));
        int left = activeArray.centerX() - cropWidth / 2;
        int top = activeArray.centerY() - cropHeight / 2;
        zoomCropRect.set(left, top, left + cropWidth, top + cropHeight);
        builder.set(CaptureRequest.SCALER_CROP_REGION, zoomCropRect);
    }

    private void applyTorch(@NonNull CaptureRequest.Builder builder) {
        boolean enabled = torchEnabled && isTorchAvailable();
        int[] aeModes = characteristics == null
                ? null
                : characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
        if (contains(aeModes, CaptureRequest.CONTROL_AE_MODE_ON)) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
        }
        builder.set(
                CaptureRequest.FLASH_MODE,
                enabled
                        ? CaptureRequest.FLASH_MODE_TORCH
                        : CaptureRequest.FLASH_MODE_OFF
        );
        if (torchVerificationPending) {
            diagnostics.log("torch request configured: requested=" + torchEnabled
                    + ", applied=" + enabled
                    + ", aeMode=" + builder.get(CaptureRequest.CONTROL_AE_MODE)
                    + ", flashMode=" + builder.get(CaptureRequest.FLASH_MODE)
                    + ", cameraId=" + cameraId);
        }
    }

    private void selectCameraAndSizes(@NonNull RoundVideoSession.CameraFacing facing)
            throws CameraAccessException {
        CameraSelection selection;
        if (facing == RoundVideoSession.CameraFacing.BACK) {
            if (rearLenses == null) {
                rearLenses = RoundVideoRearLenses.read(cameraManager, diagnostics::log);
                if (rearLenses != null && startWithWideAngle) requestedRearLens = rearLenses.widest();
            }
            if (rearLenses == null) throw new IllegalStateException("No rear video camera");
            selection = requestedRearLens == null || requestedRearLens == rearLenses.main
                    ? null : chooseRearSelection(requestedRearLens);
            if (selection == null) {
                requestedRearLens = rearLenses.main;
                if (backSelection == null) backSelection = chooseRearSelection(rearLenses.main);
                selection = backSelection;
            }
        } else {
            if (frontSelection == null) frontSelection = chooseFrontSelection();
            selection = frontSelection;
        }
        if (selection == null) throw new IllegalStateException("Requested camera is not available");
        applySelection(selection);
        StreamConfigurationMap map = selection.endpoint.sensor.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map != null) logCameraConfigurationOnce(facing, cameraId, characteristics, map.getOutputSizes(SurfaceTexture.class));
    }

    @Nullable
    private CameraSelection chooseFrontSelection() throws CameraAccessException {
        CameraSelection fallback = null;
        for (String id : cameraManager.getCameraIdList()) {
            try {
                CameraCharacteristics chars = cameraManager.getCameraCharacteristics(id);
                Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraCharacteristics.LENS_FACING_FRONT) continue;
                CameraSelection selection = planSelection(new Endpoint(id, chars), null, RoundVideoSession.CameraFacing.FRONT);
                if (selection.frameRate == requestedFrameRate) return selection;
                if (fallback == null) fallback = selection;
            } catch (CameraAccessException | RuntimeException e) {
                diagnostics.log("front camera candidate rejected: id=" + id + ", error=" + e);
            }
        }
        return fallback;
    }

    @Nullable
    private CameraSelection chooseRearSelection(@NonNull Lens lens) {
        CameraSelection fallback = null;
        for (Endpoint endpoint : lens.endpoints()) {
            if (rejectedLensRoutes.contains(endpoint.key())) continue;
            // A real lens at 30 is preferable to a crop at 60; only use a logical zoom
            // route when the separate camera and pinned output are both unavailable.
            if (fallback != null && endpoint.zoomRatio != 1f) break;
            try {
                CameraSelection selection = planSelection(endpoint, lens, RoundVideoSession.CameraFacing.BACK);
                if (selection.frameRate == requestedFrameRate) return selection;
                if (fallback == null) fallback = selection;
            } catch (RuntimeException e) {
                rejectedLensRoutes.add(endpoint.key());
                diagnostics.log("rear camera candidate rejected: route=" + endpoint.key() + ", error=" + e);
            }
        }
        return fallback;
    }

    @Nullable
    private CameraSelection selectionForFacing(@NonNull RoundVideoSession.CameraFacing facing) {
        return facing == RoundVideoSession.CameraFacing.FRONT
                ? frontSelection
                : backSelection;
    }

    @NonNull
    private CameraSelection captureSelection() {
        return selectedCamera;
    }

    private CameraInfo cameraInfo() {
        return new CameraInfo(activeFacing, activeCameraResolution, activeFrameRate, recordingSize,
                maximumZoomRatio, isTorchAvailable(),
                rearLenses == null || activeFacing != RoundVideoSession.CameraFacing.BACK
                        ? new float[0] : rearLenses.selectableRatios(rejectedLensRoutes),
                selectedCamera.lens == null ? 1f : selectedCamera.lens.ratio);
    }

    private void applySelection(@NonNull CameraSelection selection) {
        selectedCamera = selection;
        cameraId = selection.id;
        selectedFacing = selection.facing;
        characteristics = selection.characteristics;
        recordingSize = selection.recordingSize;
        sourceCropSize = selection.sourceCropSize;
        activeCameraResolution = selection.cameraResolution;
        activeFrameRate = selection.frameRate;
        activeFpsRange = selection.fpsRange;
        maximumZoomRatio = selection.maximumZoomRatio;
        reportedPhysicalId = null;
        resetCaptureFpsMeasurement();
        diagnostics.log("camera selected: facing=" + selectedFacing + ", route=" + selection.endpoint.key()
                + ", recording=" + recordingSize + ", crop=" + sourceCropSize
                + ", requestedFps=" + requestedFrameRate.getValue() + ", fpsRange=" + activeFpsRange);
    }

    private void prepareDualActiveSupport() {
        if (dualDisabled || !concurrentSwitching) {
            return;
        }
        if (requestedFrameRate == RoundVideoSession.FrameRate.FPS_60 || startWithWideAngle
                || requestedRearLens != null && requestedRearLens != rearLenses.main) {
            // Concurrent mode does not guarantee the fps and optical range of a single session.
            dualDisabled = true;
            diagnostics.log("camera dual-active skipped for extended FPS or auxiliary lens");
            return;
        }
        if (dualPairSupported) {
            dualActiveMode = true;
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            dualDisabled = true;
            diagnostics.log("camera dual-active capability: supported=false, reason=API<30");
            return;
        }
        if (isSamsungExynos()) {
            dualDisabled = true;
            diagnostics.log("camera dual-active capability: supported=false, reason=Samsung Exynos");
            return;
        }
        CameraSelection initial = captureSelection();
        RoundVideoSession.CameraFacing otherFacing = initial.facing
                == RoundVideoSession.CameraFacing.FRONT
                ? RoundVideoSession.CameraFacing.BACK
                : RoundVideoSession.CameraFacing.FRONT;
        try {
            selectCameraAndSizes(otherFacing);
            CameraSelection other = captureSelection();
            dualPairSupported = isConcurrentPair(initial.id, other.id);
            if (dualPairSupported && !isDualConfigurationCompatible(initial, other)) {
                dualPairSupported = false;
                diagnostics.log("camera dual-active capability rejected: incompatible frame rate, "
                        + "first=" + initial.recordingSize + "/" + initial.sourceCropSize
                        + ", second=" + other.recordingSize + "/" + other.sourceCropSize
                        + ", firstFps=" + initial.frameRate.getValue()
                        + ", secondFps=" + other.frameRate.getValue());
            }
            if (!dualPairSupported) dualDisabled = true;
            dualActiveMode = dualPairSupported;
            diagnostics.log("camera dual-active capability: supported="
                    + dualPairSupported
                    + ", pair=" + initial.id + "+" + other.id
                    + (dualPairSupported ? "" : ", reason=pair not advertised"));
        } catch (Exception e) {
            dualDisabled = true;
            diagnostics.log("camera dual-active capability unavailable: " + e);
        } finally {
            applySelection(initial);
        }
    }

    /**
     * The Exynos ISP driver (fimc_is) panics the kernel when a logical rear camera switches
     * physical sensors after the concurrent front camera was closed (bug 68614).
     */
    private static boolean isSamsungExynos() {
        if (!"samsung".equalsIgnoreCase(Build.MANUFACTURER)) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return "Samsung".equalsIgnoreCase(Build.SOC_MANUFACTURER);
        }
        String hardware = Build.HARDWARE == null ? "" : Build.HARDWARE.toLowerCase(Locale.US);
        return hardware.contains("exynos") || hardware.startsWith("s5e")
                || hardware.startsWith("universal");
    }

    private static boolean isDualConfigurationCompatible(
            @NonNull CameraSelection first,
            @NonNull CameraSelection second
    ) {
        return first.frameRate == second.frameRate;
    }

    private boolean isConcurrentPair(@NonNull String first, @NonNull String second)
            throws CameraAccessException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        Set<Set<String>> concurrentSets = cameraManager.getConcurrentCameraIds();
        for (Set<String> ids : concurrentSets) {
            if (ids.contains(first) && ids.contains(second)) return true;
        }
        return false;
    }

    private float readMaximumZoomRatio(@NonNull Endpoint endpoint) {
        if (endpoint.physicalId != null) return 1f;
        float maximum = 1f;
        Range<Float> range = RoundVideoRearLenses.zoomRange(endpoint.device);
        if (range != null) {
            maximum = range.getUpper() / endpoint.zoomRatio;
        } else {
            Float value = endpoint.device.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
            if (value != null) maximum = value;
        }
        return clamp(maximum, 1f, MAXIMUM_UI_ZOOM_RATIO);
    }

    private boolean isTorchAvailable() {
        return selectedCamera != null && selectedCamera.facing == RoundVideoSession.CameraFacing.BACK
                && hasFlashUnit(selectedCamera.endpoint.device) && hasFlashUnit(selectedCamera.endpoint.sensor);
    }

    private boolean isCameraTimestampRealtime() {
        return isCameraTimestampRealtime(selectedCamera.endpoint.sensor);
    }

    private static boolean isCameraTimestampRealtime(
            @Nullable CameraCharacteristics cameraCharacteristics
    ) {
        if (cameraCharacteristics == null) return false;
        Integer source = cameraCharacteristics.get(
                CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE
        );
        return source != null
                && source == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;
    }

    private static boolean hasFlashUnit(@NonNull CameraCharacteristics characteristics) {
        return Boolean.TRUE.equals(
                characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
        );
    }

    private static void setContinuousVideoAf(
            @NonNull CaptureRequest.Builder builder,
            @Nullable CameraCharacteristics cameraCharacteristics
    ) {
        int[] modes = cameraCharacteristics == null
                ? null
                : cameraCharacteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        if (contains(modes, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
        }
    }

    private static void disableVideoStabilization(CaptureRequest.Builder builder, CameraCharacteristics chars) {
        if (contains(chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES),
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)) {
            builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        }
    }

    private static void applyRecordingStabilization(CaptureRequest.Builder builder, CameraCharacteristics chars) {
        if (contains(chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION),
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)) {
            disableVideoStabilization(builder, chars);
            builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON);
        } else if (contains(chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES),
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)) {
            builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON);
        }
    }

    private CameraSelection planSelection(Endpoint endpoint, @Nullable Lens lens, RoundVideoSession.CameraFacing facing) {
        StreamConfigurationMap map = endpoint.sensor.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        if (sizes == null || sizes.length == 0) throw new IllegalStateException("No SurfaceTexture outputs");
        float aspect = sensorAspectRatio(endpoint.sensor);
        float maxZoom = readMaximumZoomRatio(endpoint);
        Range<Integer>[] deviceRanges = endpoint.device.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer>[] sensorRanges = endpoint.sensor.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        List<CaptureRequest.Key<?>> physicalKeys = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && endpoint.physicalId != null
                ? endpoint.device.getAvailablePhysicalCameraRequestKeys() : null;
        boolean canSetPhysicalRate = physicalKeys != null && physicalKeys.contains(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
        if (requestedFrameRate == RoundVideoSession.FrameRate.FPS_60 && encoderFrameRate != 30
                && !rejectedFastRoutes.contains(endpoint.key())) {
            Range<Integer> range = RoundVideoFps.chooseRange(sensorRanges, 60, canSetPhysicalRate ? null : deviceRanges);
            if (range != null && (canSetPhysicalRate || deviceRanges != null)) {
                ArrayList<Size> fast = new ArrayList<>();
                ArrayList<Size> unknown = new ArrayList<>();
                for (Size size : sizes) {
                    if (!isWithinAbsoluteLimit(size)) continue;
                    try {
                        long duration = map.getOutputMinFrameDuration(SurfaceTexture.class, size);
                        if (duration == 0L) unknown.add(size);
                        else if (RoundVideoFps.canRunAt60(duration)) fast.add(size);
                    } catch (IllegalArgumentException ignore) {
                        // Keep looking; a missing duration for one stream can't invalidate the lens.
                    }
                }
                if (fast.isEmpty()) fast = unknown;
                if (!fast.isEmpty()) {
                    OutputPair pair = chooseOutputPair(fast.toArray(new Size[0]), aspect, outputResolution, requestedCameraResolution);
                    return new CameraSelection(endpoint, lens, facing, pair, RoundVideoSession.FrameRate.FPS_60,
                            range, canSetPhysicalRate && !range.equals(RoundVideoFps.chooseRange(deviceRanges, 60, sensorRanges)), maxZoom);
                }
            }
        }
        Range<Integer> range = RoundVideoFps.chooseRange(deviceRanges, 30, null);
        OutputPair pair = chooseOutputPair(sizes, aspect, outputResolution, requestedCameraResolution);
        return new CameraSelection(endpoint, lens, facing, pair, RoundVideoSession.FrameRate.FPS_30, range, false, maxZoom);
    }

    private boolean rejectLensRoute(@NonNull Exception error) {
        CameraSelection selection = selectedCamera;
        if (selection == null || selection.lens == null
                || selection.lens == rearLenses.main && selection.lens.endpoints().size() <= 1) return false;
        if (!rejectedLensRoutes.add(selection.endpoint.key())) return false;
        if (selection == backSelection) backSelection = null;
        diagnostics.log("rear lens route rejected: " + selection.endpoint.key() + ", error=" + error);
        return selection.lens != rearLenses.main || selection.lens.isAvailable(rejectedLensRoutes);
    }

    private boolean rejectFastRoute(@NonNull Exception error) {
        CameraSelection selection = selectedCamera;
        if (selection == null || selection.frameRate != RoundVideoSession.FrameRate.FPS_60
                || !rejectedFastRoutes.add(selection.endpoint.key())) return false;
        diagnostics.log("60 fps rejected for " + selection.endpoint.key() + ": " + error);
        if (selection == frontSelection) frontSelection = null;
        if (selection == backSelection) backSelection = null;
        return true;
    }

    private void handleSessionFailure(@NonNull String reason, @Nullable Exception error) {
        if (!active || stopping) return;
        if (dualActiveMode) {
            fallbackFromDualMode(reason, error, false);
            return;
        }
        CameraSelection selection = selectedCamera;
        Exception failure = new IllegalStateException(reason, error);
        if (rejectFastRoute(failure)) {
            try {
                CameraSelection fallback = planSelection(selection.endpoint, selection.lens, selection.facing);
                if (!notifySwitchCompletion && glProcessor != null && recorder != null && recorder.isStarted()) {
                    glProcessor.beginCameraSwitch(selection.facing, selection.facing);
                }
                reconfigureOnOpenDevice(fallback);
                return;
            } catch (RuntimeException fallbackError) {
                failure.addSuppressed(fallbackError);
            }
        }
        if (rejectLensRoute(failure)) {
            if (glProcessor != null && recorder != null && recorder.isStarted()) {
                glProcessor.beginCameraSwitch(selection.facing, selection.facing);
            }
            closeAllAndReopen(reason, failure);
        } else {
            reportCameraLoss(failure);
        }
    }

    private void resetCaptureFpsMeasurement() {
        captureFpsFirstTimestampNs = 0L;
        captureFpsLastTimestampNs = 0L;
        captureFrames = 0L;
        captureLastCallbackNs = 0L;
        captureSensorIntervalCount = 0L;
        captureSensorIntervalTotalNs = 0L;
        captureSensorIntervalSquaredTotalNs = 0d;
        captureSensorIntervalMinimumNs = 0L;
        captureSensorIntervalMaximumNs = 0L;
        captureSensorGapsOver50Ms = 0L;
        captureSensorGapsOver100Ms = 0L;
        captureCallbackIntervalCount = 0L;
        captureCallbackIntervalTotalNs = 0L;
        captureCallbackIntervalMaximumNs = 0L;
    }

    private static float averageMs(long totalNs, long count) {
        return count == 0L ? 0f : totalNs / (float) count / 1_000_000f;
    }

    private static float nanosToMs(long valueNs) {
        return valueNs / 1_000_000f;
    }

    private static float standardDeviationMs(long totalNs, double squaredTotalNs, long count) {
        if (count == 0L) return 0f;
        double averageNs = totalNs / (double) count;
        double varianceNs = Math.max(0d, squaredTotalNs / count - averageNs * averageNs);
        return (float) (Math.sqrt(varianceNs) / 1_000_000d);
    }

    private void updatePreviewTransform() {
        if (!previewTransformEnabled) return;
        // The GL processor renders the preview already cropped and oriented.
        previewView.setTransform(new Matrix());
        int rotation = displayRotationDegrees();
        if (rotation != appliedDisplayRotation) postToCameraThread(this::applyDisplayRotation);
    }

    /** Rotation of the display from the device's natural orientation, in degrees. */
    private int displayRotationDegrees() {
        Display display = previewView.getDisplay();
        if (display == null) return 0;
        switch (display.getRotation()) {
            case Surface.ROTATION_90:
                return 90;
            case Surface.ROTATION_180:
                return 180;
            case Surface.ROTATION_270:
                return 270;
            default:
                return 0;
        }
    }

    private void applyDisplayRotation() {
        int rotation = displayRotationDegrees();
        if (rotation == appliedDisplayRotation || glProcessor == null) return;
        appliedDisplayRotation = rotation;
        glProcessor.setDisplayRotation(rotation);
        diagnostics.log("display rotation applied: degrees=" + rotation);
    }

    private void closeCameraAndSurfaces() {
        cancelCommonStartWait();
        switchingCamera = false;
        afterClose = AfterClose.NONE;
        // Opens still in flight are superseded: their devices are closed when they arrive.
        mainOpenRequest = null;
        warmOpenRequest = null;
        previewTransformEnabled = false;
        notifySwitchCompletion = false;
        awaitingSwitchPreviewFrame = false;
        repeatingBuilder = null;
        torchVerificationPending = false;
        pendingWarmSwitchFacing = null;
        closeCaptureSession();
        closeWarmCaptureSession();
        cameraDevice = null;
        warmCameraDevice = null;
        warmCameraSelection = null;
        if (!ownedDevices.isEmpty()) {
            cameraCloseRequestedNs = SystemClock.elapsedRealtimeNanos();
            diagnostics.log("closing camera devices: count=" + ownedDevices.size());
            for (CameraDevice device : new ArrayList<>(ownedDevices)) {
                closeDevice(device, AfterClose.NONE);
            }
        }
        if (glProcessor != null) {
            glProcessor.stop();
            glProcessor = null;
        }
        if (previewSurface != null) {
            previewSurface.release();
            previewSurface = null;
        }
        recordingSurface = null;
        secondaryRecordingSurface = null;
        dualActiveMode = false;
        activeDualSessionConfigured = false;
        warmDualSessionConfigured = false;
        activeInputSecondary = false;
    }

    private void closeCaptureSession() {
        captureSessionGeneration++;
        cancelSessionTimeouts();
        if (captureSession != null) {
            captureSession.close();
            captureSession = null;
        }
        repeatingBuilder = null;
    }

    private void closeWarmCaptureSession() {
        if (warmCaptureSession != null) {
            warmCaptureSession.close();
            warmCaptureSession = null;
        }
        warmRepeatingBuilder = null;
        warmDualSessionConfigured = false;
    }

    private void reportError(@NonNull Exception error) {
        diagnostics.error("camera error", error);
        callback.onError(error);
    }

    /**
     * Losing the camera after recording started, for example on eviction when the host goes to
     * the background, ends only the active segment so the recorded part can still be previewed.
     */
    private void reportCameraLoss(@NonNull Exception error) {
        if (recorder == null || !recorder.isStarted()) {
            reportError(error);
            return;
        }
        diagnostics.error("camera lost while recording", error);
        callback.onSegmentInterrupted(error);
    }

    private void logCameraConfigurationOnce(
            @NonNull RoundVideoSession.CameraFacing facing,
            @NonNull String id,
            @NonNull CameraCharacteristics cameraCharacteristics,
            @NonNull Size[] sizes
    ) {
        if (facing == RoundVideoSession.CameraFacing.FRONT) {
            if (frontConfigurationLogged) return;
            frontConfigurationLogged = true;
        } else {
            if (backConfigurationLogged) return;
            backConfigurationLogged = true;
        }
        Integer hardwareLevel = cameraCharacteristics.get(
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL
        );
        Integer sensorOrientation = cameraCharacteristics.get(
                CameraCharacteristics.SENSOR_ORIENTATION
        );
        Range<Integer>[] fpsRanges = cameraCharacteristics.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES
        );
        int[] aeModes = cameraCharacteristics.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES
        );
        Boolean flashAvailable = cameraCharacteristics.get(
                CameraCharacteristics.FLASH_INFO_AVAILABLE
        );
        Rect activeArray = cameraCharacteristics.get(
                CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE
        );
        diagnostics.log("camera capabilities: id=" + id
                + ", facing=" + facing
                + ", hardwareLevel=" + hardwareLevelName(hardwareLevel)
                + ", sensorOrientation=" + sensorOrientation
                + ", activeArray=" + activeArray
                + ", flashAvailable=" + flashAvailable
                + ", aeModes=" + Arrays.toString(aeModes)
                + ", fpsRanges=" + Arrays.toString(fpsRanges)
                + ", outputSizes=" + Arrays.toString(sizes));
    }

    @NonNull
    private static String hardwareLevelName(@Nullable Integer level) {
        if (level == null) return "unknown";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY) return "LEGACY";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED) return "LIMITED";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL) return "FULL";
        if (level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3) return "LEVEL_3";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && level == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL) {
            return "EXTERNAL";
        }
        return String.valueOf(level);
    }

    @NonNull
    private static String cameraErrorName(int error) {
        switch (error) {
            case CameraDevice.StateCallback.ERROR_CAMERA_IN_USE:
                return "CAMERA_IN_USE";
            case CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE:
                return "MAX_CAMERAS_IN_USE";
            case CameraDevice.StateCallback.ERROR_CAMERA_DISABLED:
                return "CAMERA_DISABLED";
            case CameraDevice.StateCallback.ERROR_CAMERA_DEVICE:
                return "CAMERA_DEVICE";
            case CameraDevice.StateCallback.ERROR_CAMERA_SERVICE:
                return "CAMERA_SERVICE";
            default:
                return "UNKNOWN";
        }
    }

    private static long elapsedMs(long startedNs) {
        return startedNs == 0
                ? -1
                : (SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000L;
    }

    /**
     * Picks the single camera stream the GL processor crops the square from. Within a tier every
     * size whose short side fits the crop is a candidate; the one whose centre square keeps the
     * widest field of view wins. A stream wider than the sensor (16:9 off a 4:3 sensor) loses
     * rows top and bottom, and a short side above the crop loses the oversize, so a 4:3 or square
     * stream whose short side equals the crop keeps the whole sensor height, like the old
     * recorder did. Ties go to the smaller stream.
     */
    @NonNull
    private static OutputPair chooseOutputPair(
            @NonNull Size[] sizes,
            float sensorAspectRatio,
            @NonNull RoundVideoSession.OutputResolution outputResolution,
            @NonNull RoundVideoSession.CameraResolution requestedResolution
    ) {
        int preferredCrop = getSourceCropSize(outputResolution, requestedResolution);
        OutputPair preferred = chooseTierPair(
                sizes,
                sensorAspectRatio,
                preferredCrop,
                requestedResolution
        );
        if (preferred != null) return preferred;

        if (outputResolution == RoundVideoSession.OutputResolution.P360
                && requestedResolution == RoundVideoSession.CameraResolution.MEDIUM) {
            OutputPair mediumFallback = chooseTierPair(
                    sizes,
                    sensorAspectRatio,
                    480,
                    RoundVideoSession.CameraResolution.MEDIUM
            );
            if (mediumFallback != null) return mediumFallback;
        }

        int lowCrop = outputResolution.getSize();
        if (requestedResolution != RoundVideoSession.CameraResolution.LOW) {
            OutputPair low = chooseTierPair(
                    sizes,
                    sensorAspectRatio,
                    lowCrop,
                    RoundVideoSession.CameraResolution.LOW
            );
            if (low != null) return low;
        }

        Size recording = chooseFallbackRecordingSize(sizes, outputResolution.getSize());
        int cropSize = Math.min(shortSide(recording), MAXIMUM_SOURCE_SHORT_SIDE);
        return new OutputPair(
                recording,
                RoundVideoSession.CameraResolution.LOW,
                cropSize
        );
    }

    @Nullable
    private static OutputPair chooseTierPair(
            @NonNull Size[] sizes,
            float sensorAspectRatio,
            int cropSize,
            @NonNull RoundVideoSession.CameraResolution resolution
    ) {
        OutputPair best = null;
        float bestCoverage = 0f;
        for (Size recording : sizes) {
            if (!isValidTierSize(recording, cropSize)) continue;
            float coverage = squareFieldCoverage(recording, cropSize, sensorAspectRatio);
            if (best == null
                    || coverage > bestCoverage
                    || coverage == bestCoverage && area(recording) < area(best.recording)) {
                best = new OutputPair(recording, resolution, cropSize);
                bestCoverage = coverage;
            }
        }
        return best;
    }

    /**
     * Fraction of the sensor's short side that the centre {@code cropSize} square of
     * {@code stream} covers. Camera2 crops a stream to its own aspect ratio inside the crop
     * region, so a stream wider than the sensor keeps only {@code sensorAspect / streamAspect}
     * of the sensor height; a narrower or square stream keeps all of it.
     */
    private static float squareFieldCoverage(
            @NonNull Size stream,
            int cropSize,
            float sensorAspectRatio
    ) {
        float streamAspect = Math.max(stream.getWidth(), stream.getHeight())
                / (float) shortSide(stream);
        float heightFraction = Math.min(1f, sensorAspectRatio / streamAspect);
        return heightFraction * cropSize / shortSide(stream);
    }

    /** Long side over short side of the active sensor area; 4:3 when unknown. */
    private static float sensorAspectRatio(@Nullable CameraCharacteristics cameraCharacteristics) {
        Rect activeArray = cameraCharacteristics == null
                ? null
                : cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (activeArray == null || activeArray.width() <= 0 || activeArray.height() <= 0) {
            return 4f / 3f;
        }
        return Math.max(activeArray.width(), activeArray.height())
                / (float) Math.min(activeArray.width(), activeArray.height());
    }

    @NonNull
    private static Size chooseFallbackRecordingSize(@NonNull Size[] sizes, int outputSize) {
        Size best = null;
        for (Size size : sizes) {
            if (!isWithinAbsoluteLimit(size) || shortSide(size) < outputSize) continue;
            if (best == null || area(size) < area(best)) best = size;
        }
        if (best != null) return best;
        for (Size size : sizes) {
            if (!isWithinAbsoluteLimit(size)) continue;
            if (best == null
                    || shortSide(size) > shortSide(best)
                    || shortSide(size) == shortSide(best) && area(size) < area(best)) {
                best = size;
            }
        }
        if (best != null) return best;
        throw new IllegalStateException("Camera has no output at or below the bandwidth cap");
    }

    private static int getSourceCropSize(
            @NonNull RoundVideoSession.OutputResolution outputResolution,
            @NonNull RoundVideoSession.CameraResolution cameraResolution
    ) {
        if (cameraResolution == RoundVideoSession.CameraResolution.LOW) {
            return outputResolution.getSize();
        }
        return cameraResolution == RoundVideoSession.CameraResolution.HIGH
                ? 2 * outputResolution.getSize() : 3 * outputResolution.getSize() / 2;
    }

    private static boolean isValidTierSize(@NonNull Size size, int cropSize) {
        int maximumShortSide = cropSize
                + cropSize * MAXIMUM_CROP_OVERSIZE_PERCENT / 100;
        int maximumLongSide = Math.min(MAXIMUM_SOURCE_LONG_SIDE, cropSize * 2);
        int shortSide = shortSide(size);
        int longSide = Math.max(size.getWidth(), size.getHeight());
        return shortSide >= cropSize
                && shortSide <= maximumShortSide
                && longSide <= maximumLongSide;
    }

    private static boolean isWithinAbsoluteLimit(@NonNull Size size) {
        return shortSide(size) <= MAXIMUM_SOURCE_SHORT_SIDE
                && Math.max(size.getWidth(), size.getHeight()) <= MAXIMUM_SOURCE_LONG_SIDE;
    }

    private static int shortSide(Size size) {
        return Math.min(size.getWidth(), size.getHeight());
    }

    private static long area(Size size) {
        return (long) size.getWidth() * size.getHeight();
    }

    private static boolean contains(@Nullable int[] values, int target) {
        if (values == null) return false;
        for (int value : values) if (value == target) return true;
        return false;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class OutputPair {
        final Size recording;
        final RoundVideoSession.CameraResolution cameraResolution;
        final int cropSize;

        OutputPair(
                Size recording,
                RoundVideoSession.CameraResolution cameraResolution,
                int cropSize
        ) {
            this.recording = recording;
            this.cameraResolution = cameraResolution;
            this.cropSize = cropSize;
        }
    }
}
