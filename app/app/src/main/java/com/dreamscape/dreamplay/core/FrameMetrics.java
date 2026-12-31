package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Technique 10: honest frame/heat/battery measurement. JankStats +
 * FrameMetrics (AndroidX, Apache-2.0) is the in-app source; Perfetto is
 * a developer-only trace tool and never ships in the APK.
 *
 * <p>Honesty rule from the study: an external counter measures what
 * Android presents, not necessarily what the game renders inside Wine.
 * Numbers here are labelled "app frame time / jank", never sold as
 * in-game FPS. Battery temperature/current accuracy on OPPO A74:
 * NOT TESTED. The AndroidX dependency itself is not added yet (offline
 * build); this core model consumes the same shape the Android layer
 * will feed from FrameMetrics callbacks.
 */
public final class FrameMetrics {
    private FrameMetrics() {}

    /** One presented frame. durationMs is total frame time; context tags the game/component. */
    public record Frame(long startEpochMilli, double durationMs, String context) {
        public Frame {
            if (startEpochMilli < 0) throw new IllegalArgumentException("start must be >= 0");
            if (!(durationMs >= 0 && durationMs <= 5000))
                throw new IllegalArgumentException("frame duration out of range: " + durationMs);
            context = context == null ? "" : context.trim();
        }
    }

    public record Summary(int frameCount, double medianMs, double p95Ms, double p99Ms,
                          int jankFrames, double jankPercent, double longestMs,
                          String honestLabel) {}

    /**
     * Jank = frame longer than twice the vsync budget (and at least
     * 32 ms, so high-refresh panels do not flag noise).
     */
    public static Summary summarize(List<Frame> frames, double refreshHz) {
        Objects.requireNonNull(frames, "frames");
        if (!(refreshHz >= 24 && refreshHz <= 240))
            throw new IllegalArgumentException("refreshHz out of range: " + refreshHz);
        String label = "App frame time (what Android presents), not in-game FPS";
        if (frames.isEmpty()) return new Summary(0, 0, 0, 0, 0, 0, 0, label);
        List<Double> durations = new ArrayList<>();
        for (Frame f : frames) durations.add(f.durationMs());
        durations.sort(Comparator.naturalOrder());
        double budget = 1000.0 / refreshHz;
        double jankThreshold = Math.max(32.0, 2 * budget);
        int jank = 0;
        for (double d : durations) if (d > jankThreshold) jank++;
        return new Summary(frames.size(), median(durations),
                percentile(durations, 95), percentile(durations, 99), jank,
                100.0 * jank / frames.size(),
                durations.get(durations.size() - 1), label);
    }

    private static double median(List<Double> sorted) {
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2)
                : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    private static double percentile(List<Double> sorted, double p) {
        int idx = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
    }

    /** Battery/thermal sample; unknown values stay explicit, never faked as zero. */
    public record PowerSample(double temperatureCelsius, int batteryPercent,
                              boolean charging, int currentMicroAmps) {
        public PowerSample {
            if (batteryPercent < -1 || batteryPercent > 100)
                throw new IllegalArgumentException("batteryPercent must be -1 or 0..100");
        }
        /** Estimated watts, or NaN when current/voltage are unknown. */
        public double estimatedWatts(double voltage) {
            if (currentMicroAmps == 0 || !(voltage > 0)) return Double.NaN;
            return Math.abs(currentMicroAmps) / 1_000_000.0 * voltage;
        }
        public String hudLine() {
            StringBuilder sb = new StringBuilder();
            if (!Double.isNaN(temperatureCelsius))
                sb.append(String.format(Locale.ROOT, "Battery %.0fC", temperatureCelsius));
            if (batteryPercent >= 0) {
                if (sb.length() > 0) sb.append(" - ");
                sb.append(batteryPercent).append('%').append(charging ? " charging" : "");
            }
            return sb.toString();
        }
    }

    /**
     * Perfetto developer trace plan (adb, off-device analysis). Generated
     * as text for the developer toolbox; traces need redaction + consent
     * before sharing because they contain process names and paths.
     */
    public static String perfettoTracePlan(String packageName, int durationSeconds) {
        if (packageName == null || !packageName.matches("[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+"))
            throw new IllegalArgumentException("Invalid package name: " + packageName);
        if (durationSeconds < 5 || durationSeconds > 120)
            throw new IllegalArgumentException("trace duration must be 5..120 seconds");
        return "# Perfetto dev trace (developer toolbox only, not in the APK)\n"
                + "# Redact process names/paths and get consent before sharing a trace.\n"
                + "adb shell perfetto -o /data/misc/perfetto-traces/dreamplay.pftrace -t "
                + durationSeconds + "s sched freq idle am wm gfx view binder_driver hal dalvik "
                + "input res memory --app " + packageName + "\n"
                + "adb pull /data/misc/perfetto-traces/dreamplay.pftrace\n";
    }
}
