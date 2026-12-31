package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Performance / thermal / battery metrics, the HUD model, and degrade
 * suggestions. The Android layer samples real sensors; this code aggregates
 * and decides. Unknown sensor values are explicit (-1 / NaN), never faked
 * as zero, and the HUD omits lines it has no data for.
 */
public final class PerfMetrics {
    private PerfMetrics() {}

    /** One sensor sample. cpu/gpu/battery -1 = unknown; temp NaN = unknown. */
    public record Sample(long epochMilli, double fps, double frameTimeMs,
                         int cpuPercent, int gpuPercent, long ramUsedMb,
                         double temperatureCelsius, int batteryPercent, boolean charging) {
        public Sample {
            if (epochMilli < 0) throw new IllegalArgumentException("epochMilli must be >= 0");
            if (!(fps >= 0 && fps <= 1000)) throw new IllegalArgumentException("fps out of range: " + fps);
            if (!(frameTimeMs >= 0 && frameTimeMs <= 1000))
                throw new IllegalArgumentException("frameTimeMs out of range: " + frameTimeMs);
            if (cpuPercent < -1 || cpuPercent > 100 || gpuPercent < -1 || gpuPercent > 100)
                throw new IllegalArgumentException("cpu/gpu percent must be -1 or 0..100");
            if (ramUsedMb < 0) throw new IllegalArgumentException("ramUsedMb must be >= 0");
            if (batteryPercent < -1 || batteryPercent > 100)
                throw new IllegalArgumentException("batteryPercent must be -1 or 0..100");
        }
    }

    public enum ThermalState { UNKNOWN, NORMAL, WARM, HOT, CRITICAL }

    public static ThermalState thermalState(double temperatureCelsius) {
        if (Double.isNaN(temperatureCelsius)) return ThermalState.UNKNOWN;
        if (temperatureCelsius >= 48) return ThermalState.CRITICAL;
        if (temperatureCelsius >= 45) return ThermalState.HOT;
        if (temperatureCelsius >= 40) return ThermalState.WARM;
        return ThermalState.NORMAL;
    }

    /** Aggregates over a sample window. Drain/remaining are NaN if unknowable. */
    public record Stats(int sampleCount, double averageFps, double medianFps,
                        double onePercentLowFps,
                        double p95FrameTimeMs, double maxTemperatureCelsius,
                        double batteryDrainPercentPerHour, double estimatedMinutesRemaining) {}

    public static Stats summarize(List<Sample> samples) {
        Objects.requireNonNull(samples, "samples");
        if (samples.isEmpty())
            return new Stats(0, 0, 0, 0, 0, Double.NaN, Double.NaN, Double.NaN);
        double fpsSum = 0;
        List<Double> frameTimes = new ArrayList<>();
        List<Double> fpsValues = new ArrayList<>();
        double maxTemp = Double.NaN;
        for (Sample s : samples) {
            fpsSum += s.fps();
            frameTimes.add(s.frameTimeMs());
            fpsValues.add(s.fps());
            if (!Double.isNaN(s.temperatureCelsius()))
                maxTemp = Double.isNaN(maxTemp) ? s.temperatureCelsius()
                        : Math.max(maxTemp, s.temperatureCelsius());
        }
        frameTimes.sort(Double::compareTo);
        fpsValues.sort(Double::compareTo);
        double p95 = frameTimes.get(Math.min(frameTimes.size() - 1,
                (int) Math.ceil(0.95 * frameTimes.size()) - 1));
        int lowIndex = Math.max(0, (int) Math.floor(0.01 * fpsValues.size()));
        double onePercentLow = fpsValues.get(Math.min(lowIndex, fpsValues.size() - 1));

        double drain = Double.NaN, minutesLeft = Double.NaN;
        Sample first = samples.get(0), last = samples.get(samples.size() - 1);
        long spanMs = last.epochMilli() - first.epochMilli();
        if (spanMs > 0 && first.batteryPercent() >= 0 && last.batteryPercent() >= 0
                && !last.charging()) {
            double used = first.batteryPercent() - last.batteryPercent();
            drain = used / (spanMs / 3_600_000.0);
            if (drain > 0) minutesLeft = last.batteryPercent() / drain * 60.0;
        }
        int n = fpsValues.size();
        double medianFps = n % 2 == 1 ? fpsValues.get(n / 2)
                : (fpsValues.get(n / 2 - 1) + fpsValues.get(n / 2)) / 2.0;
        return new Stats(samples.size(), fpsSum / samples.size(), medianFps, onePercentLow,
                p95, maxTemp, drain, minutesLeft);
    }

    /** Which HUD lines the user wants. Model only; rendering is Android-side. */
    public record HudSettings(boolean showFps, boolean showFrameTime, boolean showTemperature,
                              boolean showBattery, boolean showRam) {
        public static HudSettings minimal() { return new HudSettings(true, false, false, false, false); }
        public static HudSettings full() { return new HudSettings(true, true, true, true, true); }
    }

    /** Formatted HUD lines for one sample; unknown values produce no line. */
    public static List<String> hudLines(Sample s, HudSettings settings) {
        Objects.requireNonNull(s, "sample");
        Objects.requireNonNull(settings, "settings");
        List<String> lines = new ArrayList<>();
        if (settings.showFps())
            lines.add(String.format(Locale.ROOT, "FPS %.0f", s.fps()));
        if (settings.showFrameTime())
            lines.add(String.format(Locale.ROOT, "Frame %.1f ms", s.frameTimeMs()));
        if (settings.showTemperature() && !Double.isNaN(s.temperatureCelsius()))
            lines.add(String.format(Locale.ROOT, "Temp %.0f°C (%s)",
                    s.temperatureCelsius(), thermalState(s.temperatureCelsius())));
        if (settings.showBattery() && s.batteryPercent() >= 0)
            lines.add("Battery " + s.batteryPercent() + "%" + (s.charging() ? " charging" : ""));
        if (settings.showRam())
            lines.add("RAM " + s.ramUsedMb() + " MB");
        return List.copyOf(lines);
    }

    public enum DegradeAction {
        NONE, CAP_FPS_30, LOWER_RESOLUTION, LOWER_RESOLUTION_AND_CAP_FPS, PAUSE_AND_COOL
    }

    /**
     * @param suggestedProfile profile to switch to, null for NONE/PAUSE
     *        (pausing needs no new profile; nothing is changed silently —
     *        the UI asks, this only suggests)
     */
    public record DegradeSuggestion(DegradeAction action, String reason,
                                    CompatProfile suggestedProfile) {}

    /**
     * Suggest (never apply) a degrade step from the latest sample + window.
     * Severity order: critical heat pauses; hot or low-battery degrades
     * hard; sustained low FPS degrades resolution; warm caps FPS.
     */
    public static DegradeSuggestion suggestDegrade(Sample latest, Stats stats,
                                                   CompatProfile current, DeviceProfile device) {
        Objects.requireNonNull(latest, "latest");
        Objects.requireNonNull(stats, "stats");
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(device, "device");
        ThermalState thermal = thermalState(latest.temperatureCelsius());
        if (thermal == ThermalState.CRITICAL)
            return new DegradeSuggestion(DegradeAction.PAUSE_AND_COOL,
                    "Device is at " + Math.round(latest.temperatureCelsius())
                    + "°C. Pause and let it cool down to protect the battery.", null);
        boolean batteryCritical = latest.batteryPercent() >= 0
                && latest.batteryPercent() < 15 && !latest.charging();
        if (thermal == ThermalState.HOT || batteryCritical) {
            CompatProfile p = degraded(current, 1280, 720, 30);
            String why = thermal == ThermalState.HOT
                    ? "Device is hot (" + Math.round(latest.temperatureCelsius())
                      + "°C); lower resolution and cap FPS to cut heat."
                    : "Battery is below 15% and not charging; lower settings to last longer.";
            return new DegradeSuggestion(DegradeAction.LOWER_RESOLUTION_AND_CAP_FPS, why,
                    validOrNull(p, device));
        }
        int targetFps = current.fpsCap() == 0 ? 60 : current.fpsCap();
        if (stats.sampleCount() >= 10 && stats.averageFps() < targetFps * 0.7
                && (current.width() > 1280 || current.height() > 720)) {
            CompatProfile p = degraded(current, 1280, 720, current.fpsCap());
            return new DegradeSuggestion(DegradeAction.LOWER_RESOLUTION,
                    String.format(Locale.ROOT,
                            "Average %.0f FPS is well under the %d FPS target; "
                            + "1280x720 should run smoother.", stats.averageFps(), targetFps),
                    validOrNull(p, device));
        }
        if (thermal == ThermalState.WARM && (current.fpsCap() == 0 || current.fpsCap() > 30)) {
            CompatProfile p = degraded(current, current.width(), current.height(), 30);
            return new DegradeSuggestion(DegradeAction.CAP_FPS_30,
                    "Device is warming up; a 30 FPS cap keeps heat in check.",
                    validOrNull(p, device));
        }
        return new DegradeSuggestion(DegradeAction.NONE,
                "Performance, heat, and battery look fine.", null);
    }

    private static CompatProfile degraded(CompatProfile c, int maxW, int maxH, int fps) {
        return new CompatProfile(c.id(), c.gameName(), c.preset(), c.engine(),
                c.graphicsPath(), c.directX(),
                Math.min(c.width(), maxW), Math.min(c.height(), maxH), fps,
                c.ramLimitMb(), c.notes());
    }

    private static CompatProfile validOrNull(CompatProfile p, DeviceProfile device) {
        try {
            p.validateForDevice(device);
            return p;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
