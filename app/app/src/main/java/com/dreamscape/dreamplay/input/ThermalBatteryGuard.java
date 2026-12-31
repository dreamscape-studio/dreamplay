package com.dreamscape.dreamplay.input;

import java.util.ArrayList;
import java.util.List;

/**
 * Heat + battery guard with hysteresis and sustained-condition escalation.
 * Pure Java; Android supplies temperature / battery samples.
 *
 * <p>Why hysteresis: a single threshold at 45 °C flaps NORMAL/HOT every
 * sample when the device hovers there, spamming suggestions. Entry and exit
 * thresholds differ (enter HOT at 45, leave below 43), and a suggestion is
 * raised only after the condition holds for a sustained window, then cools
 * down before it may repeat. Suggestions are advice — this class never
 * changes a setting itself; the user (or UI policy) decides.
 *
 * <p>Battery drain uses least-squares regression over the sample window,
 * which survives the 1%-step quantization of Android battery levels far
 * better than first-minus-last.
 */
public final class ThermalBatteryGuard {

    public enum Level { UNKNOWN, NORMAL, WARM, HOT, CRITICAL }

    public enum Advice {
        NONE, CAP_FPS_30, LOWER_RESOLUTION_AND_CAP_FPS, PAUSE_AND_COOL,
        PLUG_IN_SOON, SAVE_AND_PLUG_IN
    }

    public record Reading(Level level, Advice advice, String reason,
                          double drainPercentPerHour, double minutesRemaining) {}

    // Enter thresholds; exit is enter - HYSTERESIS_C.
    static final double WARM_C = 40, HOT_C = 45, CRITICAL_C = 48, HYSTERESIS_C = 2;
    static final int BATTERY_LOW = 20, BATTERY_CRITICAL = 10;
    static final long SUSTAIN_MS = 20_000;     // condition must hold this long
    static final long ADVICE_COOLDOWN_MS = 120_000;
    private static final int MAX_SAMPLES = 240;

    private record BatterySample(long epochMilli, int percent, boolean charging) {}

    private Level level = Level.UNKNOWN;
    private Level pendingLevel = Level.UNKNOWN;
    private long pendingSinceMilli = -1;
    private Advice lastAdvice = Advice.NONE;
    private long lastAdviceMilli = Long.MIN_VALUE;
    private final List<BatterySample> battery = new ArrayList<>();

    /**
     * Feed one sensor sample. Temperature NaN / battery -1 = unknown:
     * unknown never raises or clears an alarm by itself.
     */
    public Reading onSample(long epochMilli, double temperatureCelsius,
                            int batteryPercent, boolean charging) {
        if (epochMilli < 0) throw new IllegalArgumentException("epochMilli must be >= 0");
        if (batteryPercent < -1 || batteryPercent > 100)
            throw new IllegalArgumentException("batteryPercent must be -1 or 0..100");
        if (batteryPercent >= 0) {
            battery.add(new BatterySample(epochMilli, batteryPercent, charging));
            if (battery.size() > MAX_SAMPLES) battery.remove(0);
        }
        updateLevel(epochMilli, temperatureCelsius);
        Advice advice = decideAdvice(epochMilli, batteryPercent, charging);
        double drain = drainPercentPerHour();
        double minutes = Double.NaN;
        if (!Double.isNaN(drain) && drain > 0 && batteryPercent >= 0 && !charging)
            minutes = batteryPercent / drain * 60.0;
        return new Reading(level, advice, reason(advice, temperatureCelsius,
                batteryPercent, charging), drain, minutes);
    }

    private void updateLevel(long now, double temp) {
        if (Double.isNaN(temp)) return; // unknown: hold current level
        Level raw = rawLevel(temp);
        // Hysteresis: falling out of a level needs temp below enter-2.
        if (raw.ordinal() < level.ordinal() && level != Level.UNKNOWN) {
            double exitBelow = switch (level) {
                case CRITICAL -> CRITICAL_C - HYSTERESIS_C;
                case HOT -> HOT_C - HYSTERESIS_C;
                case WARM -> WARM_C - HYSTERESIS_C;
                default -> Double.NEGATIVE_INFINITY;
            };
            if (temp >= exitBelow) raw = level;
        }
        if (raw == level) { pendingLevel = Level.UNKNOWN; pendingSinceMilli = -1; return; }
        // Escalation to CRITICAL is immediate; everything else must sustain.
        if (raw == Level.CRITICAL || level == Level.UNKNOWN) {
            level = raw; pendingLevel = Level.UNKNOWN; pendingSinceMilli = -1; return;
        }
        if (pendingLevel != raw) { pendingLevel = raw; pendingSinceMilli = now; return; }
        if (now - pendingSinceMilli >= SUSTAIN_MS) {
            level = raw; pendingLevel = Level.UNKNOWN; pendingSinceMilli = -1;
        }
    }

    static Level rawLevel(double temp) {
        if (temp >= CRITICAL_C) return Level.CRITICAL;
        if (temp >= HOT_C) return Level.HOT;
        if (temp >= WARM_C) return Level.WARM;
        return Level.NORMAL;
    }

    private Advice decideAdvice(long now, int batteryPercent, boolean charging) {
        Advice wanted;
        if (level == Level.CRITICAL) wanted = Advice.PAUSE_AND_COOL;
        else if (batteryPercent >= 0 && !charging && batteryPercent <= BATTERY_CRITICAL)
            wanted = Advice.SAVE_AND_PLUG_IN;
        else if (level == Level.HOT) wanted = Advice.LOWER_RESOLUTION_AND_CAP_FPS;
        else if (batteryPercent >= 0 && !charging && batteryPercent <= BATTERY_LOW)
            wanted = Advice.PLUG_IN_SOON;
        else if (level == Level.WARM) wanted = Advice.CAP_FPS_30;
        else wanted = Advice.NONE;

        if (wanted == Advice.NONE) { lastAdvice = Advice.NONE; return Advice.NONE; }
        boolean escalation = wanted.ordinal() > lastAdvice.ordinal()
                || lastAdvice == Advice.NONE;
        boolean cooldownOver = lastAdviceMilli == Long.MIN_VALUE
                || now - lastAdviceMilli >= ADVICE_COOLDOWN_MS;
        if (escalation || cooldownOver) {
            lastAdvice = wanted;
            lastAdviceMilli = now;
            return wanted;
        }
        return Advice.NONE; // same advice already given recently: stay quiet
    }

    private static String reason(Advice advice, double temp, int battery, boolean charging) {
        return switch (advice) {
            case NONE -> "Heat and battery look fine.";
            case PAUSE_AND_COOL -> "Device is critically hot (" + Math.round(temp)
                    + "°C). Pause and let it cool to protect the battery.";
            case LOWER_RESOLUTION_AND_CAP_FPS -> "Device is hot (" + Math.round(temp)
                    + "°C); lower resolution and cap FPS to cut heat.";
            case CAP_FPS_30 -> "Device is warming up (" + Math.round(temp)
                    + "°C); a 30 FPS cap keeps heat in check.";
            case PLUG_IN_SOON -> "Battery at " + battery + "% and not charging; plug in soon.";
            case SAVE_AND_PLUG_IN -> "Battery at " + battery
                    + "%; save your progress and plug in now.";
        };
    }

    /**
     * Least-squares drain in %/hour over unplugged samples; NaN when the
     * window is too short (&lt; 60 s) or charging dominates. A flat or
     * rising level reports 0, never a negative drain.
     */
    public double drainPercentPerHour() {
        List<BatterySample> s = new ArrayList<>();
        for (BatterySample b : battery) if (!b.charging()) s.add(b);
        if (s.size() < 2) return Double.NaN;
        long span = s.get(s.size() - 1).epochMilli() - s.get(0).epochMilli();
        if (span < 60_000) return Double.NaN;
        double n = s.size(), sx = 0, sy = 0, sxx = 0, sxy = 0;
        long t0 = s.get(0).epochMilli();
        for (BatterySample b : s) {
            double x = (b.epochMilli() - t0) / 3_600_000.0; // hours
            double y = b.percent();
            sx += x; sy += y; sxx += x * x; sxy += x * y;
        }
        double denom = n * sxx - sx * sx;
        if (denom == 0) return Double.NaN;
        double slope = (n * sxy - sx * sy) / denom; // % per hour, negative = draining
        return Math.max(0, -slope);
    }

    public Level level() { return level; }

    public void reset() {
        level = Level.UNKNOWN;
        pendingLevel = Level.UNKNOWN;
        pendingSinceMilli = -1;
        lastAdvice = Advice.NONE;
        lastAdviceMilli = Long.MIN_VALUE;
        battery.clear();
    }

    @Override public String toString() {
        return "ThermalBatteryGuard[level=" + level + ", samples=" + battery.size() + "]";
    }

}
