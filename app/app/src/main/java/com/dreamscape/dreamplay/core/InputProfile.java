package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Touch / gamepad / keyboard control profiles with remapping and
 * accessibility settings. Pure model: the Android layer renders the touch
 * controls and forwards real input events; this code decides what they mean.
 *
 * <p>Remapping never loses a binding silently: binding an action that is
 * already bound elsewhere swaps the two bindings, so every action stays
 * reachable. Accessibility settings are validated ranges, not free numbers.
 */
public final class InputProfile {

    public enum GameAction {
        MOVE_UP, MOVE_DOWN, MOVE_LEFT, MOVE_RIGHT,
        JUMP, ATTACK, INTERACT, CROUCH, RUN, BLOCK,
        MENU, PAUSE, MAP, INVENTORY, CONFIRM, CANCEL
    }

    public enum GamepadButton {
        A, B, X, Y, LB, RB, LT, RT, START, SELECT,
        DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT, L3, R3
    }

    public enum TouchKind { BUTTON, JOYSTICK, DPAD, TRIGGER }
    public enum OneHanded { OFF, LEFT, RIGHT }

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Z0-9_]{1,24}");

    /** One on-screen control. x/y are fractions of the screen (0..1). */
    public record TouchControl(String id, TouchKind kind, GameAction action,
                               double x, double y, double scale, double opacity) {
        public TouchControl {
            if (id == null || !ID_PATTERN.matcher(id).matches())
                throw new IllegalArgumentException("Invalid touch control id: " + id);
            Objects.requireNonNull(kind, "kind");
            if (kind == TouchKind.BUTTON || kind == TouchKind.TRIGGER)
                Objects.requireNonNull(action, "action for " + kind);
            if (!(x >= 0 && x <= 1) || !(y >= 0 && y <= 1))
                throw new IllegalArgumentException("Touch position must be within 0..1: " + x + "," + y);
            if (!(scale >= 0.5 && scale <= 2.5))
                throw new IllegalArgumentException("Touch scale must be 0.5..2.5: " + scale);
            if (!(opacity >= 0.1 && opacity <= 1.0))
                throw new IllegalArgumentException("Touch opacity must be 0.1..1.0: " + opacity);
        }
    }

    /** Accessibility options, all range-checked. */
    public record Accessibility(double touchScale, double touchOpacity, boolean highContrast,
                                boolean reduceMotion, OneHanded oneHanded,
                                boolean stickyButtons, double vibrationIntensity,
                                double stickDeadzone, double stickSensitivity,
                                boolean largeText) {
        public Accessibility {
            Objects.requireNonNull(oneHanded, "oneHanded");
            if (!(touchScale >= 0.5 && touchScale <= 2.5))
                throw new IllegalArgumentException("touchScale must be 0.5..2.5");
            if (!(touchOpacity >= 0.1 && touchOpacity <= 1.0))
                throw new IllegalArgumentException("touchOpacity must be 0.1..1.0");
            if (!(vibrationIntensity >= 0 && vibrationIntensity <= 1))
                throw new IllegalArgumentException("vibrationIntensity must be 0..1");
            if (!(stickDeadzone >= 0 && stickDeadzone <= 0.5))
                throw new IllegalArgumentException("stickDeadzone must be 0..0.5");
            if (!(stickSensitivity >= 0.25 && stickSensitivity <= 3.0))
                throw new IllegalArgumentException("stickSensitivity must be 0.25..3.0");
        }
        public static Accessibility defaults() {
            return new Accessibility(1.0, 0.85, false, false, OneHanded.OFF,
                    false, 0.5, 0.12, 1.0, false);
        }
    }

    private final String id;
    private final String name;
    private final List<TouchControl> touchControls;
    private final Map<GamepadButton, GameAction> gamepad;
    private final Map<String, GameAction> keyboard;
    private final Accessibility accessibility;

    public InputProfile(String id, String name, List<TouchControl> touchControls,
                        Map<GamepadButton, GameAction> gamepad,
                        Map<String, GameAction> keyboard,
                        Accessibility accessibility) {
        if (id == null || !ID_PATTERN.matcher(id).matches())
            throw new IllegalArgumentException("Invalid input profile id: " + id);
        if (name == null || name.isBlank() || name.length() > 80)
            throw new IllegalArgumentException("name must be 1..80 chars");
        this.id = id;
        this.name = name.trim();
        Objects.requireNonNull(touchControls, "touchControls");
        if (touchControls.size() > 32)
            throw new IllegalArgumentException("At most 32 touch controls");
        Set<String> seen = new java.util.HashSet<>();
        for (TouchControl c : touchControls)
            if (!seen.add(c.id()))
                throw new IllegalArgumentException("Duplicate touch control id: " + c.id());
        this.touchControls = List.copyOf(touchControls);
        Objects.requireNonNull(gamepad, "gamepad");
        EnumMap<GamepadButton, GameAction> gp = new EnumMap<>(GamepadButton.class);
        gamepad.forEach((b, a) -> gp.put(
                Objects.requireNonNull(b, "gamepad button"),
                Objects.requireNonNull(a, "gamepad action")));
        this.gamepad = Map.copyOf(gp);
        Objects.requireNonNull(keyboard, "keyboard");
        Map<String, GameAction> kb = new LinkedHashMap<>();
        keyboard.forEach((k, a) -> {
            if (k == null || !KEY_PATTERN.matcher(k).matches())
                throw new IllegalArgumentException("Invalid key name: " + k);
            kb.put(k, Objects.requireNonNull(a, "keyboard action"));
        });
        if (kb.size() > 64) throw new IllegalArgumentException("At most 64 key bindings");
        this.keyboard = Map.copyOf(kb);
        this.accessibility = Objects.requireNonNull(accessibility, "accessibility");
    }

    public String id() { return id; }
    public String name() { return name; }
    public List<TouchControl> touchControls() { return touchControls; }
    public Map<GamepadButton, GameAction> gamepad() { return gamepad; }
    public Map<String, GameAction> keyboard() { return keyboard; }
    public Accessibility accessibility() { return accessibility; }

    /** Sensible defaults: left joystick, right buttons, standard pad/keys. */
    public static InputProfile defaults(String id, String name) {
        List<TouchControl> touch = List.of(
                new TouchControl("stick-left", TouchKind.JOYSTICK, null, 0.14, 0.72, 1.0, 0.85),
                new TouchControl("btn-jump", TouchKind.BUTTON, GameAction.JUMP, 0.88, 0.74, 1.0, 0.85),
                new TouchControl("btn-attack", TouchKind.BUTTON, GameAction.ATTACK, 0.78, 0.62, 1.0, 0.85),
                new TouchControl("btn-interact", TouchKind.BUTTON, GameAction.INTERACT, 0.93, 0.56, 0.9, 0.85),
                new TouchControl("btn-menu", TouchKind.BUTTON, GameAction.MENU, 0.93, 0.14, 1.0, 0.85));
        Map<GamepadButton, GameAction> gp = new EnumMap<>(GamepadButton.class);
        gp.put(GamepadButton.A, GameAction.JUMP);
        gp.put(GamepadButton.B, GameAction.CANCEL);
        gp.put(GamepadButton.X, GameAction.ATTACK);
        gp.put(GamepadButton.Y, GameAction.INTERACT);
        gp.put(GamepadButton.LB, GameAction.BLOCK);
        gp.put(GamepadButton.RB, GameAction.RUN);
        gp.put(GamepadButton.START, GameAction.PAUSE);
        gp.put(GamepadButton.SELECT, GameAction.MAP);
        gp.put(GamepadButton.DPAD_UP, GameAction.MOVE_UP);
        gp.put(GamepadButton.DPAD_DOWN, GameAction.MOVE_DOWN);
        gp.put(GamepadButton.DPAD_LEFT, GameAction.MOVE_LEFT);
        gp.put(GamepadButton.DPAD_RIGHT, GameAction.MOVE_RIGHT);
        Map<String, GameAction> kb = new LinkedHashMap<>();
        kb.put("W", GameAction.MOVE_UP);
        kb.put("S", GameAction.MOVE_DOWN);
        kb.put("A", GameAction.MOVE_LEFT);
        kb.put("D", GameAction.MOVE_RIGHT);
        kb.put("SPACE", GameAction.JUMP);
        kb.put("E", GameAction.INTERACT);
        kb.put("ESCAPE", GameAction.PAUSE);
        kb.put("SHIFT_LEFT", GameAction.RUN);
        return new InputProfile(id, name, touch, gp, kb, Accessibility.defaults());
    }

    /**
     * Bind {@code button} to {@code action}. If another button already had
     * that action, the two buttons swap actions — no action is ever lost.
     */
    public InputProfile remapGamepad(GamepadButton button, GameAction action) {
        Objects.requireNonNull(button, "button");
        Objects.requireNonNull(action, "action");
        Map<GamepadButton, GameAction> gp = new EnumMap<>(GamepadButton.class);
        gp.putAll(gamepad);
        GameAction previous = gp.get(button);
        for (Map.Entry<GamepadButton, GameAction> e : gp.entrySet()) {
            if (e.getValue() == action && e.getKey() != button) {
                if (previous == null) gp.remove(e.getKey());
                else gp.put(e.getKey(), previous);
                break;
            }
        }
        gp.put(button, action);
        return new InputProfile(id, name, touchControls, gp, keyboard, accessibility);
    }

    /** Keyboard equivalent of {@link #remapGamepad}: swap, never lose. */
    public InputProfile remapKeyboard(String key, GameAction action) {
        if (key == null || !KEY_PATTERN.matcher(key).matches())
            throw new IllegalArgumentException("Invalid key name: " + key);
        Objects.requireNonNull(action, "action");
        Map<String, GameAction> kb = new LinkedHashMap<>(keyboard);
        GameAction previous = kb.get(key);
        String otherKey = null;
        for (Map.Entry<String, GameAction> e : kb.entrySet())
            if (e.getValue() == action && !e.getKey().equals(key)) { otherKey = e.getKey(); break; }
        if (otherKey != null) {
            if (previous == null) kb.remove(otherKey);
            else kb.put(otherKey, previous);
        }
        kb.put(key, action);
        return new InputProfile(id, name, touchControls, gamepad, kb, accessibility);
    }

    public InputProfile withAccessibility(Accessibility a) {
        return new InputProfile(id, name, touchControls, gamepad, keyboard, a);
    }

    /**
     * Touch controls as actually rendered: accessibility scale/opacity and
     * one-handed mirroring applied. Stored profile is unchanged.
     */
    public List<TouchControl> effectiveTouchControls() {
        List<TouchControl> out = new ArrayList<>();
        for (TouchControl c : touchControls) {
            double x = accessibility.oneHanded() == OneHanded.LEFT ? 1.0 - c.x() : c.x();
            double scale = clamp(c.scale() * accessibility.touchScale(), 0.5, 2.5);
            double opacity = clamp(c.opacity() * accessibility.touchOpacity(), 0.1, 1.0);
            out.add(new TouchControl(c.id(), c.kind(), c.action(), x, c.y(), scale, opacity));
        }
        return List.copyOf(out);
    }

    /** Actions with no binding on any device — UI warns instead of guessing. */
    public List<GameAction> unboundActions() {
        Set<GameAction> bound = new java.util.HashSet<>(gamepad.values());
        bound.addAll(keyboard.values());
        touchControls.forEach(c -> { if (c.action() != null) bound.add(c.action()); });
        List<GameAction> out = new ArrayList<>();
        for (GameAction a : GameAction.values()) if (!bound.contains(a)) out.add(a);
        return out;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override public boolean equals(Object o) {
        return o instanceof InputProfile other && id.equals(other.id) && name.equals(other.name)
                && touchControls.equals(other.touchControls) && gamepad.equals(other.gamepad)
                && keyboard.equals(other.keyboard) && accessibility.equals(other.accessibility);
    }
    @Override public int hashCode() {
        return Objects.hash(id, name, touchControls, gamepad, keyboard, accessibility);
    }
}
