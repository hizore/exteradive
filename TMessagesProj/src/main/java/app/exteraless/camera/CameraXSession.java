package app.exteraless.camera;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Range;
import android.util.Size;
import android.view.Display;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraControl;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraState;
import androidx.camera.core.ConcurrentCamera;
import androidx.camera.core.DisplayOrientedMeteringPointFactory;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.MirrorMode;
import androidx.camera.core.Preview;
import androidx.camera.core.SessionConfig;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;

import com.google.common.util.concurrent.ListenableFuture;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.Stories.recorder.DualCameraView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.exteraless.chats.ChatsConfig;
import app.exteraless.camera.RoundVideoRearLenses.Endpoint;
import app.exteraless.camera.RoundVideoRearLenses.Lens;

/**
 * Камера круглых видеосообщений на CameraX.
 *
 * Порт {@code com/exteragram/messenger/camera/CameraXSession.java} из exteraGram 12.9.0.
 * Третий движок рядом с Camera1 ({@link org.telegram.messenger.camera.CameraSession}) и
 * Camera2 ({@link org.telegram.messenger.camera.Camera2Session}); чем снимать, выбирает
 * {@link ChatsConfig#cameraType}.
 *
 * Что он умеет сверх Camera2:
 * <ul>
 *   <li>бесшовное переключение камер — обе линзы привязаны одновременно
 *       ({@link ConcurrentCamera}), и переключение не пересобирает сессию;</li>
 *   <li>старт на широкоугольной линзе ({@link ChatsConfig#startWithWideAngleCamera});</li>
 *   <li>отключение зеркала фронталки ({@link ChatsConfig#cameraMirrorMode});</li>
 *   <li>стабилизацию превью и 60 кадров, когда железо их тянет.</li>
 * </ul>
 *
 * Все методы, кроме явно помеченных, зовутся с UI-потока: CameraX привязывается к
 * жизненному циклу, а {@link LifecycleRegistry} требует главного потока.
 */
public class CameraXSession {

    /** Свой жизненный цикл: у нас нет Activity, к которой CameraX мог бы привязаться. */
    public static class CameraLifecycle implements LifecycleOwner {

        private final LifecycleRegistry lifecycleRegistry;

        public CameraLifecycle() {
            lifecycleRegistry = new LifecycleRegistry(this);
            lifecycleRegistry.setCurrentState(Lifecycle.State.CREATED);
        }

        @Override
        public Lifecycle getLifecycle() {
            return lifecycleRegistry;
        }

        public void start() {
            try {
                if (lifecycleRegistry.getCurrentState() != Lifecycle.State.DESTROYED) {
                    lifecycleRegistry.setCurrentState(Lifecycle.State.RESUMED);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }

        public void stop() {
            try {
                lifecycleRegistry.setCurrentState(Lifecycle.State.DESTROYED);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    /** Размер картинки, который CameraX выдал в поверхность: он же размер превью. */
    public interface PreviewSizeListener {
        void onPreviewSize(int width, int height);
    }

    private static final Range<Integer> FPS_60_RANGE = new Range<>(60, 60);
    private static final Range<Integer> FPS_30_RANGE = new Range<>(30, 30);
    private static final long REAR_LENS_TIMEOUT_MS = 2_500;
    /** Если характеристик сенсора нет, считаем его обычным 4:3. */
    private static final Size FALLBACK_SENSOR_ASPECT = new Size(4, 3);

    private static final Map<String, Boolean> STABILIZATION_SUPPORT_CACHE = new ConcurrentHashMap<>();
    private static volatile Boolean seamlessSwitchingAvailableCache;

    private final CameraLifecycle lifecycle;
    private final Preview.SurfaceProvider surfaceProviderPrimary;
    private Preview.SurfaceProvider surfaceProviderSecondary;

    ProcessCameraProvider provider;
    Camera camera;
    Camera cameraFront;
    Camera cameraBack;
    private CameraControl cameraControl;
    private CameraControl cameraControlFront;
    private CameraControl cameraControlBack;
    private CameraSelector cameraSelector;
    private Preview previewUseCase;
    private Preview previewUseCaseBack;

    private boolean isFrontface;
    private boolean isInitiated;
    private boolean isDualMode;
    private boolean isBinding;
    private boolean isTorchOn;
    private volatile int recordingFrameRate = 30;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, CameraSelector> rearSelectors = new HashMap<>();
    private final Set<String> rejectedRearRoutes = new HashSet<>();
    private final Set<String> rejectedFastRoutes = new HashSet<>();
    private final Set<LiveData<CameraState>> observedCameraStates = new HashSet<>();
    private RoundVideoRearLenses rearLenses;
    private Lens rearLens;
    private Endpoint rearEndpoint;
    private RearLensCheck rearLensCheck;
    private Runnable onBound;
    private int bindingGeneration;

    public CameraXSession(CameraLifecycle lifecycle, Preview.SurfaceProvider surfaceProvider) {
        this.lifecycle = lifecycle;
        this.surfaceProviderPrimary = surfaceProvider;
    }

    // ---- Создание и разбор ----

    public void initCamera(Context context, boolean frontface, boolean dual, float previousRearLensRatio, Runnable onReady) {
        isFrontface = frontface;
        onBound = onReady;
        final ListenableFuture<ProcessCameraProvider> future;
        try {
            future = ProcessCameraProvider.getInstance(context);
        } catch (Throwable t) {
            FileLog.e(t);
            isInitiated = false;
            return;
        }
        future.addListener(() -> {
            try {
                provider = future.get();
                if (lifecycle.getLifecycle().getCurrentState() == Lifecycle.State.DESTROYED) {
                    return;
                }
                readRearLenses(context, previousRearLensRatio);
                // A concurrent pair can't rebind a different rear camera in isolation.
                isDualMode = dual && !ChatsConfig.extendedFramesPerSecond.Bool()
                        && (rearLenses == null || rearLenses.availableCount(rejectedRearRoutes) < 2)
                        && supportsConcurrentFrontBackPair();
                lifecycle.start();
                rebindCamera();
            } catch (Exception e) {
                FileLog.e(e);
                isInitiated = false;
            }
        }, ContextCompat.getMainExecutor(context));
    }

    private void readRearLenses(Context context, float previousRearLensRatio) {
        CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) return;
        try {
            rearLenses = RoundVideoRearLenses.read(manager, FileLog::d);
            if (rearLenses != null) {
                rearLens = rearLenses.atRatio(previousRearLensRatio);
                if (rearLens == null) rearLens = ChatsConfig.startWithWideAngleCamera.Bool() ? rearLenses.widest() : rearLenses.main;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** Закрытие может прилететь с потока камеры — уводим на UI, там живёт жизненный цикл. */
    public void closeCamera() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(this::closeCamera);
            return;
        }
        try {
            if (provider != null) {
                provider.unbindAll();
            }
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            onBound = null;
            lifecycle.stop();
            isInitiated = false;
            clearCameraReferences();
        }
    }

    private void rebindCamera() {
        if (provider == null
                || lifecycle.getLifecycle().getCurrentState() == Lifecycle.State.DESTROYED
                || isBinding) {
            return;
        }
        isBinding = true;
        bindingGeneration++;
        recordingFrameRate = 30;
        clearCameraReferences();
        try {
            provider.unbindAll();
            if (isDualMode) {
                bindDualUseCases();
            } else {
                bindSingleUseCases();
            }
            isInitiated = camera != null;
        } catch (Exception e) {
            FileLog.e(e);
            isInitiated = false;
            try {
                provider.unbindAll();
            } catch (Exception e2) {
                FileLog.e(e2);
            }
            clearCameraReferences();
        } finally {
            isBinding = false;
            if (isInitiated && rearLensCheck != null) {
                mainHandler.postDelayed(rearLensCheck, REAR_LENS_TIMEOUT_MS);
            } else if (onBound != null) {
                onBound.run();
            }
        }
    }

    private void clearCameraReferences() {
        if (rearLensCheck != null) mainHandler.removeCallbacks(rearLensCheck);
        rearLensCheck = null;
        for (LiveData<CameraState> states : observedCameraStates) states.removeObservers(lifecycle);
        observedCameraStates.clear();
        cameraBack = null;
        cameraFront = null;
        camera = null;
        cameraControlBack = null;
        cameraControlFront = null;
        cameraControl = null;
        previewUseCaseBack = null;
        previewUseCase = null;
        rearEndpoint = null;
    }

    // ---- Привязка ----

    /**
     * Одна линза: сначала 60 кадров без EIS, затем 30 со стабилизацией по настройке,
     * затем без требования к частоте. На каждом шаге превью пересобирается.
     */
    private void bindSingleUseCases() {
        if (isFrontface || rearLenses == null) {
            bindSingleCamera(null);
            return;
        }
        if (!bindRearLens(rearLens) && rearLens != rearLenses.main) {
            rearLens = rearLenses.main;
            bindRearLens(rearLens);
        }
        if (camera == null) bindSingleCamera(null);
    }

    private boolean bindRearLens(Lens lens) {
        if (lens == null) return false;
        for (Endpoint endpoint : lens.endpoints()) {
            if (rejectedRearRoutes.contains(endpoint.key())) continue;
            if (bindSingleCamera(endpoint)) return true;
            rejectedRearRoutes.add(endpoint.key());
        }
        return false;
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private CameraSelector rearSelector(String id) {
        return rearSelectors.computeIfAbsent(id, ignored -> new CameraSelector.Builder()
                .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                .addCameraFilter(infos -> {
                    ArrayList<CameraInfo> matches = new ArrayList<>(1);
                    for (CameraInfo info : infos) {
                        if (id.equals(Camera2CameraInfo.from(info).getCameraId())) matches.add(info);
                    }
                    return matches;
                }).build());
    }

    private boolean bindSingleCamera(Endpoint endpoint) {
        rearEndpoint = endpoint;
        try {
            cameraSelector = isFrontface ? CameraSelector.DEFAULT_FRONT_CAMERA : endpoint == null
                    ? CameraSelector.DEFAULT_BACK_CAMERA : rearSelector(endpoint.deviceId);
            if (!provider.hasCamera(cameraSelector)) return false;
            if (endpoint != null && endpoint.usesLogicalZoom()) {
                ZoomState zoom = provider.getCameraInfo(cameraSelector).getZoomState().getValue();
                if (zoom != null && (endpoint.zoomRatio < zoom.getMinZoomRatio() - 0.001f
                        || endpoint.zoomRatio > zoom.getMaxZoomRatio() + 0.001f)) return false;
            }
            final boolean extendedFps = ChatsConfig.extendedFramesPerSecond.Bool()
                    && !rejectedFastRoutes.contains(activeRouteKey());
            final boolean stabilization = ChatsConfig.cameraStabilization.Bool()
                    && (endpoint == null || endpoint.physicalId == null && !endpoint.usesLogicalZoom())
                    && isPreviewStabilizationSupported(cameraSelector);

            if (extendedFps) {
                buildSinglePreview(false, true);
                camera = tryBindSingleAtExtendedFrameRate();
            }
            if (camera == null) {
                buildSinglePreview(stabilization, false);
                camera = tryBindSingleAtFrameRate(FPS_30_RANGE);
            }

            if (camera == null) {
                try {
                    camera = provider.bindToLifecycle(lifecycle, cameraSelector, previewUseCase);
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
            if (camera == null && stabilization) {
                buildSinglePreview(false, false);
                camera = provider.bindToLifecycle(lifecycle, cameraSelector, previewUseCase);
            }
            if (camera == null) return false;
            cameraControl = camera.getCameraControl();
            FileLog.d("RoundVideo CameraX route bound: " + activeRouteKey() + ", fps=" + recordingFrameRate);
            observeCameraState(camera);
            applyInitialZoom(camera, cameraControl);
            updateTorchState();
            return true;
        } catch (Exception e) {
            FileLog.e(e);
            if (previewUseCase != null) provider.unbind(previewUseCase);
            camera = null;
            cameraControl = null;
            return false;
        }
    }

    private void buildSinglePreview(boolean stabilization, boolean prefer60) {
        rearLensCheck = rearEndpoint != null && rearLens != rearLenses.main ? new RearLensCheck(rearEndpoint) : null;
        Preview preview = buildPreview(cameraSelector, stabilization, null, prefer60);
        previewUseCase = preview;
        preview.setSurfaceProvider(request -> {
            if (previewUseCase == preview) surfaceProviderPrimary.onSurfaceRequested(request);
            else request.willNotProvideSurface();
        });
    }

    private String activeRouteKey() {
        return rearEndpoint == null ? (isFrontface ? "front" : "back") : rearEndpoint.key();
    }

    private final class RearLensCheck extends CameraCaptureSession.CaptureCallback implements Runnable {
        private final Endpoint endpoint;
        private boolean confirmationPosted;

        RearLensCheck(Endpoint endpoint) {
            this.endpoint = endpoint;
        }

        @Override
        public void onCaptureCompleted(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request,
                                       @NonNull TotalCaptureResult result) {
            if (confirmationPosted || !session.getDevice().getId().equals(endpoint.deviceId)) return;
            String physicalId = endpoint.physicalId;
            if (endpoint.usesLogicalZoom()) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
                Float requestedZoom = request.get(CaptureRequest.CONTROL_ZOOM_RATIO);
                if (requestedZoom == null || Math.abs(requestedZoom / endpoint.zoomRatio - 1f) > 0.03f) return;
                physicalId = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
                if (!endpoint.matchesLogicalResult(physicalId, result.get(CaptureResult.LENS_FOCAL_LENGTH),
                        result.get(CaptureResult.CONTROL_ZOOM_RATIO))) return;
            }
            confirmationPosted = true;
            String activeId = physicalId;
            mainHandler.post(() -> {
                if (rearLensCheck != this) return;
                mainHandler.removeCallbacks(this);
                rearLensCheck = null;
                FileLog.d("RoundVideo CameraX lens streaming: " + endpoint.key() + ", physicalId=" + activeId);
                if (onBound != null) onBound.run();
            });
        }

        @Override
        public void run() {
            if (rearLensCheck != this) return;
            boolean retryAt30 = recordingFrameRate == 60 && rejectedFastRoutes.add(endpoint.key());
            if (!retryAt30) rejectedRearRoutes.add(endpoint.key());
            FileLog.d("RoundVideo CameraX lens did not start: " + endpoint.key() + ", retryAt30=" + retryAt30);
            rebindCamera();
        }
    }

    /**
     * Обе линзы сразу — ради переключения без паузы. Режим 60 кадров идёт через одну линзу.
     */
    private void bindDualUseCases() {
        Range<Integer> range = FPS_30_RANGE;
        ConcurrentCamera concurrent = tryBindConcurrentCameras(range);
        if (concurrent == null && range != null) {
            range = null;
            concurrent = tryBindConcurrentCameras(null);
        }
        if (concurrent == null) {
            isDualMode = false;
            bindSingleUseCases();
            return;
        }
        if (range != null) {
            recordingFrameRate = range.getLower();
        }
        for (Camera bound : concurrent.getCameras()) {
            if (bound.getCameraInfo().getLensFacing() == CameraSelector.LENS_FACING_FRONT) {
                cameraFront = bound;
                cameraControlFront = bound.getCameraControl();
                applyInitialZoom(cameraFront, cameraControlFront);
            } else {
                cameraBack = bound;
                cameraControlBack = bound.getCameraControl();
                applyInitialZoom(cameraBack, cameraControlBack);
            }
            observeCameraState(bound);
        }
        updateActiveControl(isFrontface);
        updateTorchState();
    }

    private ConcurrentCamera tryBindConcurrentCameras(Range<Integer> range) {
        try {
            final boolean sixty = FPS_60_RANGE.equals(range);

            previewUseCase = buildPreview(CameraSelector.DEFAULT_FRONT_CAMERA, false, range, sixty);
            previewUseCase.setSurfaceProvider(surfaceProviderPrimary);

            previewUseCaseBack = buildPreview(CameraSelector.DEFAULT_BACK_CAMERA, false, range, sixty);
            if (surfaceProviderSecondary != null) {
                previewUseCaseBack.setSurfaceProvider(surfaceProviderSecondary);
            }

            List<ConcurrentCamera.SingleCameraConfig> configs = new ArrayList<>(2);
            configs.add(new ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_FRONT_CAMERA,
                    new UseCaseGroup.Builder().addUseCase(previewUseCase).build(), lifecycle));
            configs.add(new ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_BACK_CAMERA,
                    new UseCaseGroup.Builder().addUseCase(previewUseCaseBack).build(), lifecycle));
            return provider.bindToLifecycle(configs);
        } catch (Exception e) {
            FileLog.e(e);
            try {
                provider.unbindAll();
            } catch (Exception e2) {
                FileLog.e(e2);
            }
            return null;
        }
    }

    private Camera tryBindSingleAtExtendedFrameRate() {
        try {
            SessionConfig.Builder builder = new SessionConfig.Builder(previewUseCase);
            Collection<Range<Integer>> supported = provider.getCameraInfo(cameraSelector).getSupportedFrameRateRanges(builder.build());
            if (rearEndpoint != null && rearEndpoint.physicalId != null) {
                Range<Integer>[] physicalRanges = rearEndpoint.sensor.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                if (physicalRanges == null) return null;
                Set<Range<Integer>> common = new HashSet<>(supported);
                common.retainAll(Arrays.asList(physicalRanges));
                supported = common;
            }
            Range<Integer> range = selectExtendedFpsRange(supported);
            if (range == null) {
                return null;
            }
            builder.setFrameRateRange(range);
            return tryBindSingleSession(builder.build(), range.getUpper());
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    private Camera tryBindSingleAtFrameRate(Range<Integer> range) {
        try {
            CameraInfo info = provider.getCameraInfo(cameraSelector);
            SessionConfig.Builder builder = new SessionConfig.Builder(previewUseCase);
            if (!info.getSupportedFrameRateRanges(builder.build()).contains(range)) {
                return null;
            }
            builder.setFrameRateRange(range);
            return tryBindSingleSession(builder.build(), range.getUpper());
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    private Camera tryBindSingleSession(SessionConfig sessionConfig, int frameRate) {
        try {
            if (!provider.getCameraInfo(cameraSelector).isSessionConfigSupported(sessionConfig)) {
                return null;
            }
            Camera bound = provider.bindToLifecycle(lifecycle, cameraSelector, sessionConfig);
            if (bound != null) {
                recordingFrameRate = frameRate;
            }
            return bound;
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    /**
     * Превью под круглое видео: 4:3, свой порядок разрешений и, если попросили,
     * стабилизация и незеркальная фронталка.
     */
    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private Preview buildPreview(CameraSelector selector, boolean stabilization,
                                 Range<Integer> range, boolean prefer60) {
        final Endpoint pinned = rearEndpoint != null && rearEndpoint.physicalId != null ? rearEndpoint : null;
        final Size sensorAspect = getSensorAspect(selector, pinned);
        final StreamConfigurationMap pinnedMap = pinned == null ? null
                : pinned.sensor.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        final Size[] physicalSizes = pinnedMap == null ? null : pinnedMap.getOutputSizes(SurfaceTexture.class);
        final Set<Size> allowedSizes = physicalSizes == null ? Collections.emptySet()
                : new HashSet<>(Arrays.asList(physicalSizes));
        final Set<Size> capable60 = prefer60 ? get60FpsCapableSizes(selector, pinnedMap) : Collections.emptySet();

        Preview.Builder builder = new Preview.Builder()
                .setResolutionSelector(new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionFilter((sizes, rotation) -> {
                            List<Size> sorted = sortRoundPreviewSizes(sizes, sensorAspect, capable60);
                            if (!allowedSizes.isEmpty()) sorted.retainAll(allowedSizes);
                            return sorted;
                        })
                        .setAllowedResolutionMode(ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION)
                        .build());
        if (range != null) {
            builder.setTargetFrameRate(range);
        }
        if (prefer60 || pinned != null || rearLensCheck != null) {
            Camera2Interop.Extender<Preview> interop = new Camera2Interop.Extender<>(builder);
            if (prefer60) interop.setCaptureRequestOption(CaptureRequest.CONTROL_CAPTURE_INTENT,
                    CaptureRequest.CONTROL_CAPTURE_INTENT_VIDEO_RECORD);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && pinned != null) {
                interop.setPhysicalCameraId(pinned.physicalId);
            }
            if (rearLensCheck != null) interop.setSessionCaptureCallback(rearLensCheck);
        }
        // При двух привязанных линзах стабилизация превью не даётся вовсе.
        builder.setPreviewStabilizationEnabled(!isDualMode && stabilization);
        if (!ChatsConfig.cameraMirrorMode.Bool()) {
            builder.setMirrorMode(MirrorMode.MIRROR_MODE_OFF);
        }
        return builder.build();
    }

    // ---- Выбор разрешения ----

    /**
     * Порядок предпочтений для круглого видео.
     * Для 60 кадров сначала размеры с нужной скоростью потока; далее разрешение
     * кружка и минимум обрезки поля зрения.
     */
    private static List<Size> sortRoundPreviewSizes(List<Size> sizes, Size sensorAspect, Set<Size> capable60) {
        List<Size> sorted = new ArrayList<>(sizes);
        final int target = com.exteragram.messenger.utils.system.SystemUtils
                .getRoundVideoResolution();
        final int comfortable = target * 2;
        final int sensorShort = Math.min(sensorAspect.getWidth(), sensorAspect.getHeight());
        final int sensorLong = Math.max(sensorAspect.getWidth(), sensorAspect.getHeight());
        sorted.sort((a, b) -> compareRoundPreviewSizes(a, b, target, comfortable, sensorShort, sensorLong, capable60));
        return sorted;
    }

    private static int compareRoundPreviewSizes(Size a, Size b, int target, int comfortable,
                                                int sensorShort, int sensorLong, Set<Size> capable60) {
        final int aShort = Math.min(a.getWidth(), a.getHeight());
        final int aLong = Math.max(a.getWidth(), a.getHeight());
        final int bShort = Math.min(b.getWidth(), b.getHeight());
        final int bLong = Math.max(b.getWidth(), b.getHeight());

        final boolean aFast = capable60.contains(a);
        if (aFast != capable60.contains(b)) {
            return aFast ? -1 : 1;
        }
        final boolean aEnough = aShort >= target;
        if (aEnough != (bShort >= target)) {
            return aEnough ? -1 : 1;
        }
        if (!aEnough) {
            int cmp = Integer.compare(bShort, aShort);
            if (cmp != 0) {
                return cmp;
            }
        }
        int cmp = Long.compare(
                calculateFieldOfViewPenalty(aShort, aLong, sensorShort, sensorLong) * bShort,
                calculateFieldOfViewPenalty(bShort, bLong, sensorShort, sensorLong) * aShort);
        if (cmp != 0) {
            return cmp;
        }
        final boolean aComfortable = aShort >= comfortable;
        if (aComfortable != (bShort >= comfortable)) {
            return aComfortable ? -1 : 1;
        }
        if (!aComfortable) {
            cmp = Integer.compare(bShort, aShort);
            if (cmp != 0) {
                return cmp;
            }
        }
        cmp = Integer.compare(Math.abs(aShort - comfortable), Math.abs(bShort - comfortable));
        if (cmp != 0) {
            return cmp;
        }
        return Long.compare((long) b.getWidth() * b.getHeight(), (long) a.getWidth() * a.getHeight());
    }

    /** Насколько кадр уже сенсора: чем шире — тем меньше штраф. */
    private static long calculateFieldOfViewPenalty(int shortSide, int longSide, int sensorShort, int sensorLong) {
        long frame = (long) shortSide * sensorLong;
        return Math.max(0L, (((long) longSide * sensorShort) - frame) * 100 - frame);
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private Set<Size> get60FpsCapableSizes(CameraSelector selector, StreamConfigurationMap pinnedMap) {
        Set<Size> result = new HashSet<>();
        try {
            if (provider == null || selector == null || !provider.hasCamera(selector)) {
                return result;
            }
            StreamConfigurationMap map = pinnedMap != null ? pinnedMap
                    : Camera2CameraInfo.from(provider.getCameraInfo(selector))
                    .getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map != null ? map.getOutputSizes(SurfaceTexture.class) : null;
            if (sizes != null) {
                for (Size size : sizes) {
                    try {
                        long minDuration = map.getOutputMinFrameDuration(SurfaceTexture.class, size);
                        // 60 and 59.94 fps, including the HAL's nanosecond rounding.
                        if (minDuration > 0 && minDuration <= 16_750_000L) result.add(size);
                    } catch (IllegalArgumentException ignored) {
                        // No duration reported for this size; keep checking the other sizes.
                    }
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return result;
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private Size getSensorAspect(CameraSelector selector, Endpoint pinned) {
        try {
            if (provider != null && selector != null && provider.hasCamera(selector)) {
                Rect array = pinned != null ? pinned.sensor.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                        : Camera2CameraInfo.from(provider.getCameraInfo(selector))
                        .getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                if (array != null && array.width() > 0 && array.height() > 0) {
                    return new Size(array.width(), array.height());
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return FALLBACK_SENSOR_ASPECT;
    }

    private static Range<Integer> selectExtendedFpsRange(Collection<Range<Integer>> ranges) {
        if (ranges == null) {
            return null;
        }
        Range<Integer> best = null;
        for (Range<Integer> range : ranges) {
            if (range == null || !range.getUpper().equals(FPS_60_RANGE.getUpper())) {
                continue;
            }
            if (FPS_60_RANGE.equals(range)) {
                return range;  // строго 60 — лучше плавающего диапазона
            }
            if (best == null || range.getLower() > best.getLower()) {
                best = range;
            }
        }
        return best;
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private boolean isPreviewStabilizationSupported(CameraSelector selector) {
        if (selector == null) {
            return false;
        }
        try {
            if (provider == null || !provider.hasCamera(selector)) {
                return false;
            }
            CameraInfo info = provider.getCameraInfo(selector);
            String id = Camera2CameraInfo.from(info).getCameraId();
            Boolean cached = STABILIZATION_SUPPORT_CACHE.get(id);
            if (cached != null) {
                return cached;
            }
            boolean supported = Preview.getPreviewCapabilities(info).isStabilizationSupported();
            STABILIZATION_SUPPORT_CACHE.put(id, supported);
            return supported;
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
    }

    // ---- Две камеры сразу ----

    /** Доступно ли бесшовное переключение: нужна и поддержка кружка, и пара линз. */
    public static boolean isRoundDualAvailable(Context context) {
        return DualCameraView.roundDualAvailableStatic(context) && isSeamlessSwitchingAvailable(context);
    }

    public static boolean isSeamlessSwitchingAvailable(Context context) {
        if (seamlessSwitchingAvailableCache != null) {
            return seamlessSwitchingAvailableCache;
        }
        seamlessSwitchingAvailableCache = SharedConfig.getDevicePerformanceClass() >= SharedConfig.PERFORMANCE_CLASS_AVERAGE
                && SharedConfig.allowPreparingHevcPlayers()
                && hasConcurrentFrontBackPair(context);
        return seamlessSwitchingAvailableCache;
    }

    /**
     * Система обещает пару «фронтальная + основная» одновременно. Спрашиваем camera2
     * напрямую: {@link ProcessCameraProvider} на этот вопрос отвечает только после
     * инициализации, а знать надо раньше — до создания сессии.
     */
    private static boolean hasConcurrentFrontBackPair(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false;
        }
        PackageManager packageManager = context.getPackageManager();
        if (packageManager == null
                || !packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT)) {
            return false;
        }
        CameraManager cameraManager = context.getSystemService(CameraManager.class);
        if (cameraManager == null) {
            return false;
        }
        try {
            for (Set<String> ids : cameraManager.getConcurrentCameraIds()) {
                boolean front = false;
                boolean back = false;
                for (String id : ids) {
                    Integer facing = cameraManager.getCameraCharacteristics(id)
                            .get(CameraCharacteristics.LENS_FACING);
                    if (facing == null) {
                        continue;
                    }
                    if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
                        front = true;
                    } else if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                        back = true;
                    }
                }
                if (front && back) {
                    return true;
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return false;
    }

    private boolean supportsConcurrentFrontBackPair() {
        if (provider == null) {
            return false;
        }
        for (List<CameraInfo> combination : provider.getAvailableConcurrentCameraInfos()) {
            boolean front = false;
            boolean back = false;
            for (CameraInfo info : combination) {
                if (info.getLensFacing() == CameraSelector.LENS_FACING_FRONT) {
                    front = true;
                } else if (info.getLensFacing() == CameraSelector.LENS_FACING_BACK) {
                    back = true;
                }
            }
            if (front && back) {
                return true;
            }
        }
        return false;
    }

    // ---- Зум, фокус, вспышка ----

    /**
     * Стартовый зум. Широкоугольная линза — это зум меньше единицы, и он приезжает не
     * сразу: пока камера не открылась, {@link ZoomState} пуст, поэтому ждём его через
     * наблюдателя и ставим минимум один раз.
     */
    private void applyInitialZoom(final Camera camera, final CameraControl control) {
        if (control == null || camera == null) {
            return;
        }
        control.setZoomRatio(getBaseZoomRatio());
        if (rearEndpoint != null) return;
        if (!wantsWideAngleStart(camera)) {
            return;
        }
        final LiveData<ZoomState> zoomState = camera.getCameraInfo().getZoomState();
        if (zoomState.getValue() != null) {
            applyWideAngle(control, zoomState.getValue());
            return;
        }
        zoomState.observe(lifecycle, new Observer<ZoomState>() {
            @Override
            public void onChanged(ZoomState state) {
                if (state == null) {
                    return;
                }
                zoomState.removeObserver(this);
                if (wantsWideAngleStart(camera)) {
                    applyWideAngle(control, state);
                }
            }
        });
    }

    private void applyWideAngle(CameraControl control, ZoomState state) {
        if (state == null || state.getMinZoomRatio() >= 1.0f) {
            return;
        }
        control.setZoomRatio(state.getMinZoomRatio());
    }

    /**
     * Основная камера — по настройке. Фронталка — всегда: у неё зум меньше единицы
     * означает не другую линзу, а полный сенсор вместо кропа (Pixel: 0.9× — это
     * 3840×2736 против 3440×2448 на «1×»), и это её штатный угол.
     */
    private boolean wantsWideAngleStart(Camera camera) {
        if (camera == null) {
            return false;
        }
        return camera.getCameraInfo().getLensFacing() == CameraSelector.LENS_FACING_FRONT
                || ChatsConfig.startWithWideAngleCamera.Bool();
    }

    public void focusToPoint(float x, float y, float viewWidth, float viewHeight) {
        Display display;
        if (cameraControl == null || camera == null || viewWidth <= 0 || viewHeight <= 0
                || (display = getDefaultDisplay()) == null) {
            return;
        }
        try {
            cameraControl.startFocusAndMetering(new FocusMeteringAction.Builder(
                    new DisplayOrientedMeteringPointFactory(display, camera.getCameraInfo(), viewWidth, viewHeight)
                            .createPoint(x, y),
                    FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE).build());
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public void setTorchEnabled(boolean enabled) {
        isTorchOn = enabled;
        updateTorchState();
    }

    /** Подсветка есть только у основной камеры, поэтому фронтальную всегда гасим. */
    private void updateTorchState() {
        try {
            if (!isDualMode) {
                if (camera == null || cameraControl == null || !camera.getCameraInfo().hasFlashUnit()) {
                    return;
                }
                boolean back = camera.getCameraInfo().getLensFacing() == CameraSelector.LENS_FACING_BACK;
                cameraControl.enableTorch(isTorchOn && back);
                return;
            }
            if (cameraControlFront != null) {
                cameraControlFront.enableTorch(false);
            }
            if (cameraControlBack == null || cameraBack == null
                    || !cameraBack.getCameraInfo().hasFlashUnit()) {
                return;
            }
            cameraControlBack.enableTorch(isTorchOn && !isFrontface);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public void setZoomRatio(float ratio) {
        if (cameraControl == null || rearLensCheck != null) {
            return;
        }
        cameraControl.setZoomRatio(Math.max(getMinZoomRatio(), Math.min(getMaxZoomRatio(), ratio)));
    }

    public float getZoomRatio() {
        ZoomState state = zoomState();
        return state == null ? 1f : state.getZoomRatio();
    }

    public float getMinZoomRatio() {
        if (isPinnedRearLens()) return 1f;
        ZoomState state = zoomState();
        return state == null ? 1f : rearEndpoint == null ? state.getMinZoomRatio()
                : Math.max(state.getMinZoomRatio(), Math.min(state.getMaxZoomRatio(), getBaseZoomRatio()));
    }

    public float getMaxZoomRatio() {
        if (isPinnedRearLens()) return 1f;
        ZoomState state = zoomState();
        return state == null ? 1f : state.getMaxZoomRatio();
    }

    public float getLinearZoom() {
        ZoomState state = zoomState();
        return state == null ? 0f : state.getLinearZoom();
    }

    private ZoomState zoomState() {
        return camera == null ? null : camera.getCameraInfo().getZoomState().getValue();
    }

    private boolean isPinnedRearLens() {
        return rearEndpoint != null && rearEndpoint.physicalId != null;
    }

    public float getBaseZoomRatio() {
        return rearEndpoint == null ? 1f : rearEndpoint.zoomRatio;
    }

    boolean hasRearEndpoint() {
        return rearEndpoint != null;
    }

    // ---- Переключение камер ----

    public void switchCamera() {
        isFrontface = !isFrontface;
        if (isDualMode && cameraFront != null && cameraBack != null) {
            // Обе линзы уже привязаны — меняется только та, с которой снимаем.
            updateActiveControl(isFrontface);
            updateTorchState();
        } else {
            rebindCamera();
        }
    }

    public float[] getRearLensRatios() {
        return isFrontface || isDualMode || rearLenses == null || rearEndpoint == null ? new float[0]
                : rearLenses.selectableRatios(rejectedRearRoutes);
    }

    public float getRearLensRatio() {
        return rearEndpoint != null && rearLens != null ? rearLens.ratio : 1f;
    }

    public boolean canSelectRearLens(float ratio) {
        if (!isReady() || isFrontface || isDualMode || rearLenses == null || rearEndpoint == null) return false;
        Lens lens = rearLenses.atRatio(ratio);
        return lens != null && lens.isAvailable(rejectedRearRoutes);
    }

    public void selectRearLens(float ratio) {
        if (!canSelectRearLens(ratio)) return;
        rearLens = rearLenses.atRatio(ratio);
        rebindCamera();
    }

    private void updateActiveControl(boolean frontface) {
        camera = frontface ? cameraFront : cameraBack;
        cameraControl = frontface ? cameraControlFront : cameraControlBack;
    }

    public void setSecondSurfaceProvider(Preview.SurfaceProvider surfaceProvider) {
        surfaceProviderSecondary = surfaceProvider;
        if (isInitiated && isDualMode && previewUseCaseBack != null) {
            previewUseCaseBack.setSurfaceProvider(surfaceProvider);
        }
    }

    // ---- Состояние ----

    public boolean isInitiated() {
        return isInitiated;
    }

    public boolean isReady() {
        return isInitiated && !isBinding && rearLensCheck == null && camera != null;
    }

    public boolean isDualMode() {
        return isDualMode;
    }

    public boolean isFrontface() {
        return isFrontface;
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    public String getActiveCameraId() {
        if (camera == null) {
            return null;
        }
        try {
            return Camera2CameraInfo.from(camera.getCameraInfo()).getCameraId();
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    public boolean isActiveCameraFrontface() {
        if (camera == null) {
            return isFrontface;
        }
        switch (camera.getCameraInfo().getLensFacing()) {
            case CameraSelector.LENS_FACING_FRONT:
                return true;
            case CameraSelector.LENS_FACING_BACK:
                return false;
            default:
                return isFrontface;
        }
    }

    public int getRecordingFrameRate() {
        return recordingFrameRate;
    }

    public int getDisplayOrientation() {
        Display display = getDefaultDisplay();
        int rotation = display != null ? display.getRotation() : Surface.ROTATION_0;
        switch (rotation) {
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

    private void observeCameraState(Camera camera) {
        try {
            int generation = bindingGeneration;
            String route = activeRouteKey();
            LiveData<CameraState> states = camera.getCameraInfo().getCameraState();
            observedCameraStates.add(states);
            states.observe(lifecycle, state -> {
                CameraState.StateError error = state.getError();
                if (error == null) {
                    if (state.getType() == CameraState.Type.OPEN && this.camera == camera
                            && rearLensCheck != null && rearEndpoint != null && rearEndpoint.usesLogicalZoom()
                            && cameraControl != null) {
                        cameraControl.setZoomRatio(getBaseZoomRatio());
                    }
                    return;
                }
                FileLog.e("CameraX camera state error: code=" + error.getCode() + " type=" + state.getType());
                if (error.getCause() != null) {
                    FileLog.e(error.getCause());
                }
                if (error.getCode() == CameraState.ERROR_STREAM_CONFIG && !isDualMode) {
                    mainHandler.post(() -> {
                        if (this.camera != camera || bindingGeneration != generation || isBinding) return;
                        boolean retryAt30 = recordingFrameRate == 60 && rejectedFastRoutes.add(route);
                        if (retryAt30 || (rearEndpoint != null && rejectedRearRoutes.add(route))) {
                            FileLog.d("CameraX retry: route=" + route + ", retryAt30=" + retryAt30);
                            rebindCamera();
                        }
                    });
                }
            });
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static Display getDefaultDisplay() {
        DisplayManager manager = (DisplayManager) ApplicationLoader.applicationContext
                .getSystemService(Context.DISPLAY_SERVICE);
        return manager != null ? manager.getDisplay(Display.DEFAULT_DISPLAY) : null;
    }

    // ---- Поверхность ----

    /**
     * Мост между CameraX и текстурой GL-потока: CameraX сам просит поверхность, мы
     * отдаём ему {@link SurfaceTexture} кружка и сообщаем наверх итоговый размер —
     * сперва запрошенный, потом уточнённый по кадрированию.
     */
    public static Preview.SurfaceProvider createSurfaceProvider(final Context context,
                                                                final SurfaceTexture surfaceTexture,
                                                                final PreviewSizeListener listener) {
        return request -> {
            try {
                final Size resolution = request.getResolution();
                listener.onPreviewSize(resolution.getWidth(), resolution.getHeight());
                request.setTransformationInfoListener(ContextCompat.getMainExecutor(context), info -> {
                    Rect crop = info.getCropRect();
                    listener.onPreviewSize(
                            crop.width() > 0 ? crop.width() : resolution.getWidth(),
                            crop.height() > 0 ? crop.height() : resolution.getHeight());
                });
                surfaceTexture.setDefaultBufferSize(resolution.getWidth(), resolution.getHeight());
                final Surface surface = new Surface(surfaceTexture);
                request.provideSurface(surface, ContextCompat.getMainExecutor(context), result -> {
                    request.clearTransformationInfoListener();
                    surface.release();
                });
            } catch (Exception e) {
                FileLog.e(e);
                request.willNotProvideSurface();
            }
        };
    }
}
