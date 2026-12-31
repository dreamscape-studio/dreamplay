package com.dreamscape.dreamplay.input;

import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.InputProfile.GameAction;
import com.dreamscape.dreamplay.core.InputProfile.GamepadButton;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runtime gamepad + keyboard engines. Pure Java; Android forwards
 * KeyEvent / MotionEvent values, this decides held actions and edges.
 *
 * <p>Gamepad: analog triggers use hysteresis (press &gt;= 0.55, release
 * &lt;= 0.35) so a resting finger near the threshold cannot chatter.
 * Sticks reuse the radial deadzone. Disconnect releases everything.
 *
 * <p>Keyboard: auto-repeat DOWN events are suppressed (only the first
 * counts as a press edge), modifiers are tracked separately, and a
 * stuck-key watchdog releases keys held implausibly long without repeat
 * (e.g. the UP was lost when the window lost focus).
 */
public final class GamepadKeyboardEngine {

    public static final double TRIGGER_PRESS = 0.55;
    public static final double TRIGGER_RELEASE = 0.35;
    public static final long STUCK_KEY_MS = 30_000;

    private final InputProfile profile;
    private final Set<GamepadButton> padHeld = EnumSet.noneOf(GamepadButton.class);
    private final Map<GamepadButton, Boolean> triggerState = new EnumMap<>(GamepadButton.class);
    private TouchEngine.StickVector leftStick = TouchEngine.StickVector.ZERO;
    private TouchEngine.StickVector rightStick = TouchEngine.StickVector.ZERO;
    private boolean padConnected;

    private final Map<String, Long> keysHeldSince = new java.util.HashMap<>();
    private final Set<String> modifiers = new HashSet<>();

    public GamepadKeyboardEngine(InputProfile profile) {
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    // ---- gamepad ----

    public void onPadConnected() { padConnected = true; }

    /** Disconnect: nothing may stay held from a vanished pad. */
    public void onPadDisconnected() {
        padConnected = false;
        padHeld.clear();
        triggerState.clear();
        leftStick = TouchEngine.StickVector.ZERO;
        rightStick = TouchEngine.StickVector.ZERO;
    }

    public boolean padConnected() { return padConnected; }

    /** Digital button event; returns true if this was a fresh press edge. */
    public boolean onPadButton(GamepadButton button, boolean pressed) {
        Objects.requireNonNull(button, "button");
        if (!padConnected) return false;
        if (pressed) return padHeld.add(button);
        padHeld.remove(button);
        return false;
    }

    /** Analog trigger 0..1 with hysteresis; returns true on press edge. */
    public boolean onPadTrigger(GamepadButton trigger, double value) {
        Objects.requireNonNull(trigger, "trigger");
        if (!(value >= 0 && value <= 1))
            throw new IllegalArgumentException("trigger value must be 0..1: " + value);
        if (!padConnected) return false;
        boolean was = triggerState.getOrDefault(trigger, false);
        boolean now = was ? value > TRIGGER_RELEASE : value >= TRIGGER_PRESS;
        triggerState.put(trigger, now);
        if (now) padHeld.add(trigger); else padHeld.remove(trigger);
        return now && !was;
    }

    public void onPadSticks(double lx, double ly, double rx, double ry) {
        for (double v : new double[]{lx, ly, rx, ry})
            if (!(v >= -1 && v <= 1))
                throw new IllegalArgumentException("stick axis must be -1..1: " + v);
        if (!padConnected) return;
        var a = profile.accessibility();
        leftStick = TouchEngine.applyDeadzone(lx, ly, a.stickDeadzone(), a.stickSensitivity());
        rightStick = TouchEngine.applyDeadzone(rx, ry, a.stickDeadzone(), a.stickSensitivity());
    }

    public TouchEngine.StickVector leftStick() { return leftStick; }
    public TouchEngine.StickVector rightStick() { return rightStick; }

    public Set<GameAction> padActions() {
        Set<GameAction> out = EnumSet.noneOf(GameAction.class);
        for (GamepadButton b : padHeld) {
            GameAction a = profile.gamepad().get(b);
            if (a != null) out.add(a);
        }
        return Set.copyOf(out);
    }

    // ---- keyboard ----

    private static final Set<String> MODIFIER_KEYS = Set.of(
            "SHIFT_LEFT", "SHIFT_RIGHT", "CTRL_LEFT", "CTRL_RIGHT", "ALT_LEFT", "ALT_RIGHT");

    /**
     * Key event. {@code repeat} marks OS auto-repeat; repeats refresh the
     * watchdog but never create a new press edge.
     * Returns true only on a fresh press edge of a bound key.
     */
    public boolean onKey(String key, boolean pressed, boolean repeat, long epochMilli) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("key required");
        if (epochMilli < 0) throw new IllegalArgumentException("epochMilli must be >= 0");
        if (MODIFIER_KEYS.contains(key)) {
            if (pressed) modifiers.add(key); else modifiers.remove(key);
        }
        if (pressed) {
            boolean fresh = !keysHeldSince.containsKey(key);
            keysHeldSince.put(key, epochMilli);
            return fresh && !repeat && profile.keyboard().containsKey(key);
        }
        keysHeldSince.remove(key);
        return false;
    }

    public Set<String> modifiers() { return Set.copyOf(modifiers); }

    /** Release keys with no event for {@link #STUCK_KEY_MS}; returns them. */
    public Set<String> sweepStuckKeys(long nowMilli) {
        Set<String> stuck = new HashSet<>();
        keysHeldSince.entrySet().removeIf(e -> {
            boolean s = nowMilli - e.getValue() > STUCK_KEY_MS;
            if (s) stuck.add(e.getKey());
            return s;
        });
        modifiers.removeAll(stuck);
        return Set.copyOf(stuck);
    }

    /** Focus loss: every key and modifier is released at once. */
    public void releaseAllKeys() {
        keysHeldSince.clear();
        modifiers.clear();
    }

    public Set<GameAction> keyboardActions() {
        Set<GameAction> out = EnumSet.noneOf(GameAction.class);
        for (String k : keysHeldSince.keySet()) {
            GameAction a = profile.keyboard().get(k);
            if (a != null) out.add(a);
        }
        return Set.copyOf(out);
    }
}
