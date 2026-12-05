package app.exteraless.camera;

import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.util.Range;
import android.util.Size;
import android.util.SizeF;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Routes for rear lenses visible through the public Camera2 API. */
public final class RoundVideoRearLenses {
    public static final class Endpoint {
        public final String deviceId;
        public final CameraCharacteristics device;
        public final String physicalId;
        public final CameraCharacteristics sensor;
        public final float zoomRatio;
        private final String expectedPhysicalId;
        private final float expectedFocalLength;

        public Endpoint(String deviceId, CameraCharacteristics device) {
            this(deviceId, device, null, device, 1f);
        }

        private Endpoint(String deviceId, CameraCharacteristics device, String physicalId,
                          CameraCharacteristics sensor, float zoomRatio) {
            this(deviceId, device, physicalId, sensor, zoomRatio, null, 0f);
        }

        private Endpoint(String deviceId, CameraCharacteristics device, String physicalId,
                          CameraCharacteristics sensor, float zoomRatio, String expectedPhysicalId,
                          float expectedFocalLength) {
            this.deviceId = deviceId;
            this.device = device;
            this.physicalId = physicalId;
            this.sensor = sensor;
            this.zoomRatio = zoomRatio;
            this.expectedPhysicalId = expectedPhysicalId;
            this.expectedFocalLength = expectedFocalLength;
        }

        public String key() {
            return deviceId + (physicalId != null ? "/" + physicalId
                    : zoomRatio != 1f ? "@" + zoomRatio : "");
        }

        public boolean usesLogicalZoom() {
            return zoomRatio != 1f;
        }

        /** A telephoto crop isn't a lens change just because the HAL accepted the zoom request. */
        public boolean matchesLogicalResult(String activeId, Float focalLength, Float appliedZoom) {
            if (appliedZoom != null && (!Float.isFinite(appliedZoom) || Math.abs(appliedZoom / zoomRatio - 1f) > 0.03f)) return false;
            if (expectedPhysicalId != null && activeId != null) return expectedPhysicalId.equals(activeId);
            if (expectedFocalLength > 0f && focalLength != null) {
                return Math.abs(focalLength / expectedFocalLength - 1f) <= 0.035f;
            }
            // A HAL can expose a wider view without publishing its physical IDs. An applied
            // zoom-out still gives a wider view, but doesn't prove which sensor supplied it.
            return zoomRatio < 1f && appliedZoom != null && appliedZoom < 1f;
        }
    }

    public static final class Lens {
        public final float ratio;
        private final ArrayList<Endpoint> endpoints = new ArrayList<>(2);

        public List<Endpoint> endpoints() {
            return Collections.unmodifiableList(endpoints);
        }

        private Lens(float ratio) {
            this.ratio = ratio;
        }

        public boolean isAvailable(Set<String> rejected) {
            for (Endpoint endpoint : endpoints) {
                if (!rejected.contains(endpoint.key())) return true;
            }
            return false;
        }
    }

    public final Lens main;
    private final List<Lens> ordered;

    private RoundVideoRearLenses(Lens main, List<Lens> ordered) {
        this.main = main;
        this.ordered = ordered;
    }

    public int availableCount(Set<String> rejected) {
        int count = 0;
        for (Lens lens : ordered) if (lens.isAvailable(rejected)) count++;
        return count;
    }

    public Lens widest() {
        return ordered.get(0);
    }

    public Lens atRatio(float ratio) {
        for (Lens lens : ordered) if (lens.ratio == ratio) return lens;
        return null;
    }

    public float[] selectableRatios(Set<String> rejected) {
        float[] ratios = new float[availableCount(rejected)];
        int i = 0;
        for (Lens lens : ordered) if (lens.isAvailable(rejected)) ratios[i++] = lens.ratio;
        return ratios;
    }

    public static RoundVideoRearLenses read(CameraManager manager, Consumer<String> log)
            throws CameraAccessException {
        Map<String, CameraCharacteristics> publicRear = new LinkedHashMap<>();
        for (String id : manager.getCameraIdList()) {
            try {
                CameraCharacteristics chars = manager.getCameraCharacteristics(id);
                if (isVideoRear(chars)) publicRear.put(id, chars);
            } catch (CameraAccessException | RuntimeException e) {
                log.accept("rear camera metadata unavailable: id=" + id + ", error=" + e);
            }
        }
        if (publicRear.isEmpty()) return null;

        String mainId = publicRear.keySet().iterator().next();
        // Some phones expose the main sensor both on its own and as a logical camera member.
        // Open the logical camera in this case, so we keep the HAL's full zoom range at 1x.
        for (Map.Entry<String, CameraCharacteristics> camera : publicRear.entrySet()) {
            if (physicalIds(camera.getValue()).contains(mainId)) {
                mainId = camera.getKey();
                break;
            }
        }
        CameraCharacteristics mainDevice = publicRear.get(mainId);
        Range<Float> zoom = zoomRange(mainDevice);
        Set<String> mainPhysicalIds = physicalIds(mainDevice);
        Map<String, CameraCharacteristics> physical = readPhysical(manager, publicRear, mainPhysicalIds, log);
        float widest = 0f;
        for (CameraCharacteristics chars : physical.values()) {
            widest = Math.max(widest, squareHalfFovTangent(chars));
        }

        float reference = squareHalfFovTangent(mainDevice);
        boolean hasZoomOut = zoom != null && zoom.getLower() < 0.99f;
        if (physical.size() >= 2 && widest > 0f && hasZoomOut) {
            // On some HALs the logical focal length describes the widest lens, not 1x.
            float expected = widest * zoom.getLower();
            float bestError = 0.15f;
            for (CameraCharacteristics chars : physical.values()) {
                float tangent = squareHalfFovTangent(chars);
                float error = Math.abs(tangent / expected - 1f);
                if (error < bestError) {
                    reference = tangent;
                    bestError = error;
                }
            }
        }

        Lens main = new Lens(1f);
        main.endpoints.add(new Endpoint(mainId, mainDevice));
        ArrayList<Lens> lenses = new ArrayList<>();
        lenses.add(main);
        // Use the HAL's own ultrawide stop when it describes the same lens. Sensor and
        // logical FOVs can differ a little because the HAL corrects lens distortion.
        Lens wideStop = hasZoomOut ? new Lens(zoom.getLower()) : null;
        if (wideStop != null) lenses.add(wideStop);
        for (Map.Entry<String, CameraCharacteristics> camera : publicRear.entrySet()) {
            if (camera.getKey().equals(mainId)) continue;
            float ratio = opticalRatio(reference, camera.getValue());
            if (isAuxiliary(ratio)) {
                lensFor(lenses, ratio, wideStop).endpoints.add(new Endpoint(camera.getKey(), camera.getValue()));
            } else if (ratio > 0f && mainPhysicalIds.contains(camera.getKey())) {
                // A dual-stream or vendor-specific logical camera may refuse the recording
                // configuration even though its public main sensor can handle it on its own.
                main.endpoints.add(new Endpoint(camera.getKey(), camera.getValue()));
            }
        }
        for (Map.Entry<String, CameraCharacteristics> camera : physical.entrySet()) {
            float ratio = opticalRatio(reference, camera.getValue());
            if (!isAuxiliary(ratio)) continue;
            Lens lens = lensFor(lenses, ratio, wideStop);
            // Even a public camera ID can be refused when opened directly; try both paths.
            addPhysicalEndpoint(lens, mainId, mainDevice, camera);
            if (lens == wideStop || ratio > 1f) {
                addLogicalFallback(lens, mainId, mainDevice, zoom, camera, physical);
            }
        }
        for (Map.Entry<String, CameraCharacteristics> camera : publicRear.entrySet()) {
            if (camera.getKey().equals(mainId)) continue;
            // Some phones have a separate logical group behind a non-default camera ID.
            Map<String, CameraCharacteristics> sensors = readPhysical(manager, publicRear, physicalIds(camera.getValue()), log);
            Range<Float> groupZoom = zoomRange(camera.getValue());
            // Logical zoom ratios are relative to this device's own 1x, not the main camera's.
            boolean sameBase = Math.abs(opticalRatio(reference, camera.getValue()) - 1f) < 0.12f;
            for (Map.Entry<String, CameraCharacteristics> sensor : sensors.entrySet()) {
                float ratio = opticalRatio(reference, sensor.getValue());
                if (isAuxiliary(ratio)) {
                    Lens lens = lensFor(lenses, ratio, wideStop);
                    addPhysicalEndpoint(lens, camera.getKey(), camera.getValue(), sensor);
                    if (sameBase) addLogicalFallback(lens, camera.getKey(), camera.getValue(), groupZoom, sensor, sensors);
                }
            }
        }
        if (wideStop != null && !hasLogicalEndpoint(wideStop, mainId)) {
            wideStop.endpoints.add(new Endpoint(mainId, mainDevice, null, mainDevice, zoom.getLower()));
        }
        // Group all physical routes before their logical zoom fallback, even if two
        // physical sensors have a similar angle of view or multiple parents expose them.
        for (Lens lens : lenses) {
            lens.endpoints.sort(Comparator.comparingInt(endpoint -> endpoint.physicalId != null ? 1
                    : endpoint.zoomRatio == 1f ? 0 : 2));
        }
        lenses.removeIf(lens -> lens.endpoints.isEmpty());
        lenses.sort(Comparator.comparingDouble(lens -> lens.ratio));
        for (Lens lens : lenses) {
            ArrayList<String> routes = new ArrayList<>();
            for (Endpoint endpoint : lens.endpoints) routes.add(endpoint.key());
            log.accept("rear lens stop " + lens.ratio + "x: " + routes);
        }
        return new RoundVideoRearLenses(main, lenses);
    }

    private static Map<String, CameraCharacteristics> readPhysical(CameraManager manager,
            Map<String, CameraCharacteristics> publicRear, Set<String> physicalIds, Consumer<String> log) {
        if (physicalIds.isEmpty()) return Collections.emptyMap();
        Map<String, CameraCharacteristics> physical = new LinkedHashMap<>();
        ArrayList<String> ids = new ArrayList<>(physicalIds);
        Collections.sort(ids);
        for (String id : ids) {
            try {
                CameraCharacteristics chars = publicRear.get(id);
                if (chars == null) chars = manager.getCameraCharacteristics(id);
                Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                // Missing PRIVATE output sizes forbid pinning this sensor, but its optics
                // still tell us which zoom ratio can select it on the logical device.
                if ((facing == null || facing == CameraCharacteristics.LENS_FACING_BACK)
                        && squareHalfFovTangent(chars) > 0f) physical.put(id, chars);
            } catch (CameraAccessException | RuntimeException e) {
                // Physical IDs may be visible but not queryable (in particular on API 28).
                log.accept("physical rear camera metadata unavailable: id=" + id + ", error=" + e);
            }
        }
        return physical;
    }

    private static void addPhysicalEndpoint(Lens lens, String parentId, CameraCharacteristics parent,
                                            Map.Entry<String, CameraCharacteristics> sensor) {
        if (hasVideoOutput(sensor.getValue())) {
            lens.endpoints.add(new Endpoint(parentId, parent, sensor.getKey(), sensor.getValue(), 1f));
        }
    }

    private static void addLogicalFallback(Lens lens, String id, CameraCharacteristics chars, Range<Float> zoom,
                                           Map.Entry<String, CameraCharacteristics> sensor,
                                           Map<String, CameraCharacteristics> group) {
        float ratio = lens.ratio;
        if (zoom == null || ratio < zoom.getLower() * 0.85f || ratio > zoom.getUpper() * 1.04f
                || (ratio < 1f && (zoom.getLower() >= 0.99f || zoom.getLower() > ratio * 1.18f))) return;
        if (hasLogicalEndpoint(lens, id)) return;
        // Ask slightly past the optical stop so the HAL can cross its switch hysteresis.
        float value = ratio < 1f ? zoom.getLower() : Math.min(zoom.getUpper(), ratio * 1.12f);
        lens.endpoints.add(new Endpoint(id, chars, null, chars, value, sensor.getKey(), uniqueFocalLength(sensor, group)));
    }

    private static boolean hasLogicalEndpoint(Lens lens, String deviceId) {
        for (Endpoint endpoint : lens.endpoints) {
            if (endpoint.deviceId.equals(deviceId) && endpoint.usesLogicalZoom()) return true;
        }
        return false;
    }

    private static float uniqueFocalLength(Map.Entry<String, CameraCharacteristics> sensor,
                                           Map<String, CameraCharacteristics> group) {
        float focal = focalLength(sensor.getValue());
        for (Map.Entry<String, CameraCharacteristics> other : group.entrySet()) {
            if (!other.getKey().equals(sensor.getKey()) && Math.abs(focalLength(other.getValue()) / focal - 1f) <= 0.07f) {
                return 0f;
            }
        }
        return focal;
    }

    private static Lens lensFor(List<Lens> lenses, float ratio, Lens wideStop) {
        if (wideStop != null && ratio < 1f && Math.abs(wideStop.ratio / ratio - 1f) <= 0.18f) return wideStop;
        for (Lens lens : lenses) {
            if (lens != wideStop && Math.abs(lens.ratio / ratio - 1f) <= 0.12f) return lens;
        }
        Lens lens = new Lens(ratio);
        lenses.add(lens);
        return lens;
    }

    private static Set<String> physicalIds(CameraCharacteristics chars) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? chars.getPhysicalCameraIds() : Collections.emptySet();
    }

    public static Range<Float> zoomRange(CameraCharacteristics chars) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) : null;
    }

    private static boolean isVideoRear(CameraCharacteristics chars) {
        Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
        return facing != null && facing == CameraCharacteristics.LENS_FACING_BACK && hasVideoOutput(chars);
    }

    private static boolean hasVideoOutput(CameraCharacteristics chars) {
        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        return sizes != null && sizes.length > 0;
    }

    private static boolean isAuxiliary(float ratio) {
        return Float.isFinite(ratio) && ratio > 0f && (ratio < 0.89f || ratio > 1.14f);
    }

    private static float opticalRatio(float reference, CameraCharacteristics chars) {
        float tangent = squareHalfFovTangent(chars);
        return tangent > 0f ? reference / tangent : 0f;
    }

    /** Use the sensor's short side: the recorded image is cropped to a square. */
    private static float squareHalfFovTangent(CameraCharacteristics chars) {
        float focal = focalLength(chars);
        SizeF size = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        Size pixels = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        Rect active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (focal <= 0f || size == null) return 0f;
        float width = size.getWidth();
        float height = size.getHeight();
        if (active != null && pixels != null && pixels.getWidth() > 0 && pixels.getHeight() > 0) {
            width *= active.width() / (float) pixels.getWidth();
            height *= active.height() / (float) pixels.getHeight();
        }
        return Math.min(width, height) / (2f * focal);
    }

    private static float focalLength(CameraCharacteristics chars) {
        float[] focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        return focals != null && focals.length > 0 && Float.isFinite(focals[0]) ? focals[0] : 0f;
    }
}
