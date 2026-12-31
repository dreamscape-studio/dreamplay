package com.dreamscape.dreamplay.core;

/**
 * Local power/autotuning policy (GameNative powercontrol idea, original
 * code; Samsung Performance SDK and every closed driver stay excluded).
 * A small PID-style FPS-cap controller plus hard thermal/battery floors:
 * autotuning may only lower load on a hot or critical device, never raise
 * it past the preset cap. A74 behaviour is NOT TESTED on device.
 */
public final class PowerControl {
    private PowerControl() {}

    public record State(int fpsCap, double integral, double previousError) {}

    public record Decision(int newFpsCap, String reason, State state) {}

    public static final int MIN_CAP = 15;
    public static final double HOT_CELSIUS = 45.0;
    public static final double CRITICAL_CELSIUS = 50.0;

    /**
     * One control step toward {@code targetFps}. Heat and battery override
     * the controller; anti-cheat titles are refused by FileDetect upstream
     * and must not reach autotuning at all.
     */
    public static Decision step(State state, int presetCap, double measuredFps,
                                double tempCelsius, int batteryPercent,
                                boolean charging) {
        if (state == null) throw new IllegalArgumentException("state required");
        if (presetCap < MIN_CAP) throw new IllegalArgumentException("presetCap too low");
        if (tempCelsius >= CRITICAL_CELSIUS)
            return hold(state, MIN_CAP, "Critical temperature: cap forced to minimum.");
        if (tempCelsius >= HOT_CELSIUS) {
            int lowered = Math.max(MIN_CAP, Math.min(state.fpsCap(), presetCap) - 10);
            return hold(state, lowered, "Hot device: FPS cap lowered to protect thermals.");
        }
        if (!charging && batteryPercent >= 0 && batteryPercent <= 15) {
            int lowered = Math.max(MIN_CAP, Math.min(state.fpsCap(), 30));
            return hold(state, lowered, "Battery critical and not charging: cap limited.");
        }
        double error = presetCap - measuredFps; // headroom when positive
        double integral = clamp(state.integral() + error, -200, 200);
        double derivative = error - state.previousError();
        double adjust = 0.10 * error + 0.005 * integral + 0.02 * derivative;
        int next = (int) Math.round(state.fpsCap() + clamp(adjust, -5, 5));
        next = Math.max(MIN_CAP, Math.min(presetCap, next)); // never above preset
        return new Decision(next,
                next == state.fpsCap() ? "Holding cap." : "Autotuned cap toward preset.",
                new State(next, integral, error));
    }

    private static Decision hold(State s, int cap, String reason) {
        return new Decision(cap, reason, new State(cap, 0, 0));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
