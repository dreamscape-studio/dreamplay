package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * UNIFIED performance HUD — the single survivor of core {@code PerfMetrics}
 * (sensor samples, thermal/battery stats, degrade suggestions, EN HUD lines)
 * and lane-input {@code HudModel} (frame-time ring buffer, p95/p99, jank,
 * AR/EN labels, input latency, refresh throttle).
 *
 * <p>Conflict resolutions (PLAN.md §3):
 * <ul>
 *   <li>1%-low: HudModel's worst-1%-mean-interval definition wins over
 *       PerfMetrics' percentile-index pick (the index version understates
 *       stutter on small windows).</li>
 *   <li>FPS is measured from frame intervals (HudModel), never a target/cap;
 *       PerfMetrics' sampled fps is dropped as a duplicate source of truth.</li>
 *   <li>Thermal thresholds (40/45/48), battery drain + minutes-remaining and
 *       degrade severity order come from PerfMetrics; ring buffer, jank,
 *       p99, AR labels, input-latency line and 4 Hz throttle from HudModel.</li>
 *   <li>Unknown sensors (-1 / NaN) produce no line in both — kept.</li>
 * </ul>
 */
public final class PerfHud {

    public enum Language { EN, AR }
    public enum ThermalState { UNKNOWN, NORMAL, WARM, HOT, CRITICAL }
    public enum DegradeAction { NONE, CAP_FPS_30, LOWER_RESOLUTION, LOWER_RESOLUTION_AND_CAP_FPS, PAUSE_AND_COOL }

    public record Settings(boolean fps, boolean frameTime, boolean temperature,
                           boolean battery, boolean ram, boolean inputLatency,
                           Language language, double textScale, long refreshMs) {
        public Settings {
            Objects.requireNonNull(language, "language");
            if (!(textScale >= 0.75 && textScale <= 2.0))
                throw new IllegalArgumentException("textScale must be 0.75..2.0");
            if (refreshMs < 100 || refreshMs > 2000)
                throw new IllegalArgumentException("refreshMs must be 100..2000");
        }
        public static Settings minimal() {
            return new Settings(true, false, false, false, false, false, Language.EN, 1.0, 250);
        }
        public static Settings full(Language lang) {
            return new Settings(true, true, true, true, true, true, lang, 1.0, 250);
        }
    }

    /** Sensor snapshot; -1 / NaN = unknown, never rendered as zero. */
    public record Sensors(long epochMilli, double temperatureCelsius, int batteryPercent,
                          boolean charging, long ramUsedMb, long inputLatencyMs,
                          int cpuPercent, int gpuPercent) {
        public Sensors {
            if (batteryPercent < -1 || batteryPercent > 100)
                throw new IllegalArgumentException("batteryPercent must be -1 or 0..100");
            if (ramUsedMb < -1) throw new IllegalArgumentException("ramUsedMb must be -1 or >= 0");
            if (inputLatencyMs < -1) throw new IllegalArgumentException("inputLatencyMs must be -1 or >= 0");
            if (cpuPercent < -1 || cpuPercent > 100 || gpuPercent < -1 || gpuPercent > 100)
                throw new IllegalArgumentException("cpu/gpu percent must be -1 or 0..100");
        }
        public static Sensors unknown(long t) {
            return new Sensors(t, Double.NaN, -1, false, -1, -1, -1, -1);
        }
    }

    public record Stats(int frames, double fps, double avgFrameMs,
                        double p95FrameMs, double p99FrameMs,
                        double onePercentLowFps, int jankFrames,
                        double maxTemperatureCelsius,
                        double batteryDrainPercentPerHour,
                        double estimatedMinutesRemaining) {}

    public record DegradeSuggestion(DegradeAction action, String reason,
                                    int suggestedWidth, int suggestedHeight,
                                    int suggestedFpsCap) {}

    private static final int CAPACITY = 600; // ~10 s at 60 FPS
    private final double[] intervalsMs = new double[CAPACITY];
    private int head, count;
    private long lastFrameMilli = -1;
    private long lastLinesMilli = Long.MIN_VALUE;
    private List<String> cachedLines = List.of();
    private final double frameBudgetMs;
    private Sensors firstSensors, lastSensors;
    private double maxTemp = Double.NaN;

    /** @param targetFps frame budget derives from it (60 -> 16.7 ms). */
    public PerfHud(int targetFps) {
        if (targetFps < 10 || targetFps > 240)
            throw new IllegalArgumentException("targetFps must be 10..240");
        this.frameBudgetMs = 1000.0 / targetFps;
    }

    /** Record one presented frame. Out-of-order timestamps are ignored. */
    public void onFrame(long epochMilli) {
        if (epochMilli < 0) throw new IllegalArgumentException("epochMilli must be >= 0");
        if (lastFrameMilli >= 0) {
            double interval = epochMilli - lastFrameMilli;
            if (interval <= 0) return;
            if (interval <= 1000) { // >1 s is a pause, not a frame
                intervalsMs[head] = interval;
                head = (head + 1) % CAPACITY;
                if (count < CAPACITY) count++;
            }
        }
        lastFrameMilli = epochMilli;
    }

    /** Record a sensor sample (thermal/battery window for drain estimate). */
    public void onSensors(Sensors s) {
        Objects.requireNonNull(s, "sensors");
        if (firstSensors == null) firstSensors = s;
        lastSensors = s;
        if (!Double.isNaN(s.temperatureCelsius()))
            maxTemp = Double.isNaN(maxTemp) ? s.temperatureCelsius()
                    : Math.max(maxTemp, s.temperatureCelsius());
    }

    public static ThermalState thermalState(double temperatureCelsius) {
        if (Double.isNaN(temperatureCelsius)) return ThermalState.UNKNOWN;
        if (temperatureCelsius >= 48) return ThermalState.CRITICAL;
        if (temperatureCelsius >= 45) return ThermalState.HOT;
        if (temperatureCelsius >= 40) return ThermalState.WARM;
        return ThermalState.NORMAL;
    }

    public Stats stats() {
        double drain = Double.NaN, minutesLeft = Double.NaN;
        if (firstSensors != null && lastSensors != null) {
            long spanMs = lastSensors.epochMilli() - firstSensors.epochMilli();
            if (spanMs > 0 && firstSensors.batteryPercent() >= 0
                    && lastSensors.batteryPercent() >= 0 && !lastSensors.charging()) {
                double used = firstSensors.batteryPercent() - lastSensors.batteryPercent();
                drain = used / (spanMs / 3_600_000.0);
                if (drain > 0) minutesLeft = lastSensors.batteryPercent() / drain * 60.0;
            }
        }
        if (count == 0)
            return new Stats(0, 0, 0, 0, 0, 0, 0, maxTemp, drain, minutesLeft);
        double[] sorted = Arrays.copyOf(intervalsMs, count);
        Arrays.sort(sorted);
        double sum = 0;
        int jank = 0;
        for (double v : sorted) { sum += v; if (v > frameBudgetMs * 2) jank++; }
        double avg = sum / count;
        int lowCount = Math.max(1, (int) Math.ceil(count * 0.01));
        double worstSum = 0;
        for (int i = 0; i < lowCount; i++) worstSum += sorted[count - 1 - i];
        double oneLow = 1000.0 / (worstSum / lowCount);
        return new Stats(count, 1000.0 / avg, avg,
                percentile(sorted, 0.95), percentile(sorted, 0.99),
                oneLow, jank, maxTemp, drain, minutesLeft);
    }

    private static double percentile(double[] sorted, double q) {
        int idx = Math.min(sorted.length - 1, (int) Math.ceil(q * sorted.length) - 1);
        return sorted[Math.max(0, idx)];
    }

    /** HUD lines, refreshed at most every {@code settings.refreshMs}. */
    public List<String> lines(Settings s, Sensors sensors, long nowMilli) {
        Objects.requireNonNull(s, "settings");
        Objects.requireNonNull(sensors, "sensors");
        if (lastLinesMilli != Long.MIN_VALUE && nowMilli - lastLinesMilli < s.refreshMs())
            return cachedLines;
        lastLinesMilli = nowMilli;
        Stats st = stats();
        boolean ar = s.language() == Language.AR;
        List<String> out = new ArrayList<>();
        if (s.fps() && st.frames() > 0)
            out.add(String.format(Locale.ROOT, "%s %.0f (1%% %.0f)",
                    ar ? "الإطارات" : "FPS", st.fps(), st.onePercentLowFps()));
        if (s.frameTime() && st.frames() > 0)
            out.add(String.format(Locale.ROOT, "%s %.1f ms (p95 %.1f)",
                    ar ? "زمن الإطار" : "Frame", st.avgFrameMs(), st.p95FrameMs()));
        if (s.temperature() && !Double.isNaN(sensors.temperatureCelsius()))
            out.add(String.format(Locale.ROOT, "%s %.0f°C (%s)",
                    ar ? "الحرارة" : "Temp", sensors.temperatureCelsius(),
                    thermalState(sensors.temperatureCelsius())));
        if (s.battery() && sensors.batteryPercent() >= 0)
            out.add((ar ? "البطارية " : "Battery ") + sensors.batteryPercent() + "%"
                    + (sensors.charging() ? (ar ? " يشحن" : " charging") : ""));
        if (s.ram() && sensors.ramUsedMb() >= 0)
            out.add((ar ? "الذاكرة " : "RAM ") + sensors.ramUsedMb() + " MB");
        if (s.inputLatency() && sensors.inputLatencyMs() >= 0)
            out.add((ar ? "زمن الاستجابة " : "Input ") + sensors.inputLatencyMs() + " ms");
        cachedLines = List.copyOf(out);
        return cachedLines;
    }

    /**
     * Suggest (never apply) a degrade step. Severity: critical heat pauses;
     * hot/low-battery degrades hard; sustained low FPS lowers resolution;
     * warm caps FPS. Caller maps width/height/fps onto its profile type.
     */
    public DegradeSuggestion suggestDegrade(Sensors latest, int currentWidth,
                                            int currentHeight, int currentFpsCap) {
        Objects.requireNonNull(latest, "latest");
        ThermalState thermal = thermalState(latest.temperatureCelsius());
        if (thermal == ThermalState.CRITICAL)
            return new DegradeSuggestion(DegradeAction.PAUSE_AND_COOL,
                    "Device is at " + Math.round(latest.temperatureCelsius())
                    + "°C. Pause and let it cool down to protect the battery.",
                    currentWidth, currentHeight, currentFpsCap);
        boolean batteryCritical = latest.batteryPercent() >= 0
                && latest.batteryPercent() < 15 && !latest.charging();
        if (thermal == ThermalState.HOT || batteryCritical) {
            String why = thermal == ThermalState.HOT
                    ? "Device is hot (" + Math.round(latest.temperatureCelsius())
                      + "°C); lower resolution and cap FPS to cut heat."
                    : "Battery is below 15% and not charging; lower settings to last longer.";
            return new DegradeSuggestion(DegradeAction.LOWER_RESOLUTION_AND_CAP_FPS, why,
                    Math.min(currentWidth, 1280), Math.min(currentHeight, 720), 30);
        }
        Stats st = stats();
        int targetFps = currentFpsCap == 0 ? 60 : currentFpsCap;
        if (st.frames() >= 10 && st.fps() < targetFps * 0.7
                && (currentWidth > 1280 || currentHeight > 720))
            return new DegradeSuggestion(DegradeAction.LOWER_RESOLUTION,
                    String.format(Locale.ROOT,
                            "Average %.0f FPS is well under the %d FPS target; 1280x720 should run smoother.",
                            st.fps(), targetFps),
                    1280, 720, currentFpsCap);
        if (thermal == ThermalState.WARM && (currentFpsCap == 0 || currentFpsCap > 30))
            return new DegradeSuggestion(DegradeAction.CAP_FPS_30,
                    "Device is warming up; a 30 FPS cap keeps heat in check.",
                    currentWidth, currentHeight, 30);
        return new DegradeSuggestion(DegradeAction.NONE,
                "Performance, heat, and battery look fine.",
                currentWidth, currentHeight, currentFpsCap);
    }

    public void reset() {
        head = 0; count = 0; lastFrameMilli = -1;
        lastLinesMilli = Long.MIN_VALUE; cachedLines = List.of();
        firstSensors = null; lastSensors = null; maxTemp = Double.NaN;
    }
}
