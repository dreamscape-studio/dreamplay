package com.dreamscape.dreamplay.input;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Measurement HUD model: frame-time ring buffer with honest statistics.
 * Pure Java; the Android layer feeds real frame timestamps and renders lines.
 *
 * <p>Honesty rules: FPS comes from measured frame intervals (never a target
 * or cap), p95/p99 and 1%-low expose stutter an average hides, jank is
 * counted against the frame budget, unknown sensors produce no line, and
 * line refresh is throttled (default 4 Hz) so the HUD itself stays cheap.
 * Labels exist in English and Arabic; digits stay digits in both.
 */
public final class HudModel {

    public enum Language { EN, AR }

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
            return new Settings(true, false, false, false, false, false,
                    Language.EN, 1.0, 250);
        }
        public static Settings full(Language lang) {
            return new Settings(true, true, true, true, true, true, lang, 1.0, 250);
        }
    }

    /** Sensor snapshot; -1 / NaN = unknown, never rendered as zero. */
    public record Sensors(double temperatureCelsius, int batteryPercent,
                          boolean charging, long ramUsedMb, long inputLatencyMs) {
        public Sensors {
            if (batteryPercent < -1 || batteryPercent > 100)
                throw new IllegalArgumentException("batteryPercent must be -1 or 0..100");
            if (ramUsedMb < -1) throw new IllegalArgumentException("ramUsedMb must be -1 or >= 0");
            if (inputLatencyMs < -1) throw new IllegalArgumentException("inputLatencyMs must be -1 or >= 0");
        }
        public static Sensors unknown() { return new Sensors(Double.NaN, -1, false, -1, -1); }
    }

    public record FrameStats(int frames, double fps, double avgFrameMs,
                             double p95FrameMs, double p99FrameMs,
                             double onePercentLowFps, int jankFrames) {}

    private static final int CAPACITY = 600; // ~10 s at 60 FPS
    private final double[] intervalsMs = new double[CAPACITY];
    private int head, count;
    private long lastFrameMilli = -1;
    private long lastLinesMilli = Long.MIN_VALUE;
    private List<String> cachedLines = List.of();
    private final double frameBudgetMs;

    /** @param targetFps frame budget derives from it (60 -&gt; 16.7 ms). */
    public HudModel(int targetFps) {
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

    public FrameStats stats() {
        if (count == 0) return new FrameStats(0, 0, 0, 0, 0, 0, 0);
        double[] sorted = Arrays.copyOf(intervalsMs, count);
        // Ring buffer holds the newest `count` intervals; before it wraps
        // they are exactly [0,count), after wrapping all slots are valid.
        Arrays.sort(sorted);
        double sum = 0;
        int jank = 0;
        for (double v : sorted) { sum += v; if (v > frameBudgetMs * 2) jank++; }
        double avg = sum / count;
        double p95 = percentile(sorted, 0.95);
        double p99 = percentile(sorted, 0.99);
        int lowCount = Math.max(1, (int) Math.ceil(count * 0.01));
        double worstSum = 0;
        for (int i = 0; i < lowCount; i++) worstSum += sorted[count - 1 - i];
        double oneLow = 1000.0 / (worstSum / lowCount);
        return new FrameStats(count, 1000.0 / avg, avg, p95, p99, oneLow, jank);
    }

    private static double percentile(double[] sorted, double q) {
        int idx = Math.min(sorted.length - 1, (int) Math.ceil(q * sorted.length) - 1);
        return sorted[Math.max(0, idx)];
    }

    /**
     * HUD lines, refreshed at most every {@code settings.refreshMs};
     * calls inside the window return the cached lines unchanged.
     */
    public List<String> lines(Settings s, Sensors sensors, long nowMilli) {
        Objects.requireNonNull(s, "settings");
        Objects.requireNonNull(sensors, "sensors");
        if (nowMilli - lastLinesMilli < s.refreshMs() && lastLinesMilli != Long.MIN_VALUE)
            return cachedLines;
        lastLinesMilli = nowMilli;
        FrameStats st = stats();
        boolean ar = s.language() == Language.AR;
        List<String> out = new ArrayList<>();
        if (s.fps() && st.frames() > 0)
            out.add(String.format(Locale.ROOT, "%s %.0f (1%% %.0f)",
                    ar ? "الإطارات" : "FPS", st.fps(), st.onePercentLowFps()));
        if (s.frameTime() && st.frames() > 0)
            out.add(String.format(Locale.ROOT, "%s %.1f ms (p95 %.1f)",
                    ar ? "زمن الإطار" : "Frame", st.avgFrameMs(), st.p95FrameMs()));
        if (s.temperature() && !Double.isNaN(sensors.temperatureCelsius()))
            out.add(String.format(Locale.ROOT, "%s %.0f°C",
                    ar ? "الحرارة" : "Temp", sensors.temperatureCelsius()));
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

    public void reset() {
        head = 0; count = 0; lastFrameMilli = -1;
        lastLinesMilli = Long.MIN_VALUE; cachedLines = List.of();
    }
}
