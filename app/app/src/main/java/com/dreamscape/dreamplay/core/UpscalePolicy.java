package com.dreamscape.dreamplay.core;

import java.util.Locale;
import java.util.Objects;

/**
 * Technique 3: spatial upscaling (SGSR1) for the Adreno 610 class and
 * frame generation (ZeroFG) for strong devices only.
 *
 * <p>The decisive distinction from the study: spatial upscaling works on
 * the final frame in the presentation layer, so it fits a Winlator-style
 * pipeline. Temporal upscaling needs motion vectors/depth/jitter from
 * inside the game and is NOT integrated. ZeroFG needs Vulkan 1.3 +
 * synchronization2; the reference device is Vulkan 1.1, so it is refused
 * there even if a probe lies about the Vulkan version (same rule as
 * modern DXVK). Quality/cost on Adreno 610: NOT TESTED.
 */
public final class UpscalePolicy {
    private UpscalePolicy() {}

    public enum Mode { OFF, SGSR1_SPATIAL, ZEROFG_FRAMEGEN }

    /** Render scale bounds for spatial upscale; below 0.5 quality collapses. */
    public static final double MIN_RENDER_SCALE = 0.5;
    public static final double MAX_RENDER_SCALE = 1.0;

    public record Decision(Mode mode, double renderScale, double sharpness,
                           int renderWidth, int renderHeight,
                           String userLabel, String warning) {}

    /**
     * Decide for a display size. SGSR1 is the default candidate on old
     * Adreno; ZeroFG only when every gate passes. Never silently upgrades
     * a weak device to frame generation.
     */
    public static Decision decide(DeviceProfile device, int displayWidth, int displayHeight,
                                  double requestedScale, boolean frameGenOptIn,
                                  boolean synchronization2) {
        Objects.requireNonNull(device, "device");
        if (displayWidth <= 0 || displayHeight <= 0)
            throw new IllegalArgumentException("display size must be positive");
        double scale = clampScale(requestedScale);
        if (frameGenOptIn && zeroFgRejection(device, true, synchronization2) == null) {
            return new Decision(Mode.ZEROFG_FRAMEGEN, scale, 0.5,
                    scaled(displayWidth, scale), scaled(displayHeight, scale),
                    "Frame generation (experimental)",
                    "Generated frames add input latency; this is smoothness, not performance. "
                            + "Heat and latency on this device: NOT TESTED.");
        }
        if (scale >= 1.0) {
            return new Decision(Mode.OFF, 1.0, 0.0, displayWidth, displayHeight,
                    "Native resolution", "");
        }
        return new Decision(Mode.SGSR1_SPATIAL, scale, 0.5,
                scaled(displayWidth, scale), scaled(displayHeight, scale),
                "Spatial upscale + sharpen",
                "Renders lower, upscales in one pass. Quality on "
                        + device.gpuModel() + ": NOT TESTED yet.");
    }

    private static int scaled(int display, double scale) {
        return Math.max(1, (int) Math.round(display * scale));
    }

    public static double clampScale(double requested) {
        if (Double.isNaN(requested)) throw new IllegalArgumentException("render scale is NaN");
        return Math.max(MIN_RENDER_SCALE, Math.min(MAX_RENDER_SCALE, requested));
    }

    /**
     * Null if ZeroFG may run, else the plain reason. Old Adreno is refused
     * outright: a claimed Vulkan 1.3 on an Adreno 610 (e.g. an unverified
     * Turnip build) does not unlock it without device measurement.
     */
    public static String zeroFgRejection(DeviceProfile device, boolean optIn,
                                         boolean synchronization2) {
        Objects.requireNonNull(device, "device");
        if (!optIn) return "frame generation is opt-in only";
        if (device.isOldAdreno())
            return "frame generation needs a Vulkan 1.3 class GPU; " + device.gpuModel()
                    + " is Vulkan 1.1 class and stays on spatial upscale";
        if (!device.vulkanAtLeast(1, 3))
            return "frame generation needs Vulkan 1.3+, device reports "
                    + device.vulkanMajor() + "." + device.vulkanMinor();
        if (!synchronization2)
            return "frame generation needs the synchronization2 feature, not reported here";
        if (device.isThermallyThrottled())
            return "device is hot (" + device.temperatureCelsius()
                    + "C); frame generation would add heat";
        if (device.isBatteryCritical())
            return "battery is critical and not charging; frame generation is refused";
        return null;
    }

    /**
     * BSD-3-Clause forbids using the Qualcomm/Snapdragon name to endorse
     * the product: UI labels must stay generic.
     */
    public static String validateUserLabel(String label) {
        if (label == null || label.isBlank())
            throw new IllegalArgumentException("upscale label must not be blank");
        String low = label.toLowerCase(Locale.ROOT);
        if (low.contains("qualcomm") || low.contains("snapdragon"))
            throw new IllegalArgumentException(
                    "label must not use the Qualcomm/Snapdragon name (BSD-3-Clause non-endorsement)");
        return label.trim();
    }
}
