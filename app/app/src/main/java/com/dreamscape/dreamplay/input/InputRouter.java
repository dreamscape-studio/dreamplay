package com.dreamscape.dreamplay.input;

import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.InputProfile.GameAction;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Unifies touch + gamepad + keyboard into one per-frame input snapshot.
 * The game loop calls {@link #poll()} once per frame and gets held actions,
 * fresh press/release edges since the last poll, and one movement vector.
 *
 * <p>Analog precedence: the most recently active source wins (touch stick,
 * pad left stick, or WASD-style digital movement), so putting the pad down
 * and touching the screen never fights. Digital movement is normalized so
 * diagonals are not faster.
 */
public final class InputRouter {

    public enum Source { NONE, TOUCH, GAMEPAD, KEYBOARD }

    /** One frame of unified input. Edges are relative to the previous poll. */
    public record Frame(Set<GameAction> held, Set<GameAction> pressed,
                        Set<GameAction> released, TouchEngine.StickVector move,
                        Source moveSource) {}

    private final TouchEngine touch;
    private final GamepadKeyboardEngine padKeys;
    private Set<GameAction> previousHeld = Set.of();
    private Source lastAnalogSource = Source.NONE;

    public InputRouter(InputProfile profile) {
        Objects.requireNonNull(profile, "profile");
        this.touch = new TouchEngine(profile);
        this.padKeys = new GamepadKeyboardEngine(profile);
    }

    public TouchEngine touch() { return touch; }
    public GamepadKeyboardEngine padKeys() { return padKeys; }

    /** Call when an analog source produces a non-zero vector. */
    public void noteAnalogActivity(Source source) {
        if (source == Source.TOUCH || source == Source.GAMEPAD) lastAnalogSource = source;
    }

    public Frame poll() {
        Set<GameAction> held = EnumSet.noneOf(GameAction.class);
        held.addAll(touch.heldActions());
        held.addAll(padKeys.padActions());
        held.addAll(padKeys.keyboardActions());

        // Movement: analog (last active) beats digital; digital is fallback.
        TouchEngine.StickVector move = TouchEngine.StickVector.ZERO;
        Source moveSource = Source.NONE;
        TouchEngine.StickVector touchStick = touch.stick();
        TouchEngine.StickVector padStick = padKeys.leftStick();
        if (lastAnalogSource == Source.TOUCH && touchStick.magnitude() > 0) {
            move = touchStick; moveSource = Source.TOUCH;
        } else if (lastAnalogSource == Source.GAMEPAD && padStick.magnitude() > 0) {
            move = padStick; moveSource = Source.GAMEPAD;
        } else if (touchStick.magnitude() > 0) {
            move = touchStick; moveSource = Source.TOUCH;
        } else if (padStick.magnitude() > 0) {
            move = padStick; moveSource = Source.GAMEPAD;
        } else {
            double dx = (held.contains(GameAction.MOVE_RIGHT) ? 1 : 0)
                      - (held.contains(GameAction.MOVE_LEFT) ? 1 : 0);
            double dy = (held.contains(GameAction.MOVE_DOWN) ? 1 : 0)
                      - (held.contains(GameAction.MOVE_UP) ? 1 : 0);
            if (dx != 0 || dy != 0) {
                double mag = Math.hypot(dx, dy);
                move = new TouchEngine.StickVector(dx / mag, dy / mag);
                moveSource = Source.KEYBOARD;
            }
        }
        // Analog movement also surfaces as digital directions for games
        // that only read keys (threshold 0.5, dominant axis not required).
        if (moveSource == Source.TOUCH || moveSource == Source.GAMEPAD) {
            if (move.x() > 0.5) held.add(GameAction.MOVE_RIGHT);
            if (move.x() < -0.5) held.add(GameAction.MOVE_LEFT);
            if (move.y() > 0.5) held.add(GameAction.MOVE_DOWN);
            if (move.y() < -0.5) held.add(GameAction.MOVE_UP);
        }

        Set<GameAction> pressed = EnumSet.noneOf(GameAction.class);
        Set<GameAction> released = EnumSet.noneOf(GameAction.class);
        for (GameAction a : held) if (!previousHeld.contains(a)) pressed.add(a);
        for (GameAction a : previousHeld) if (!held.contains(a)) released.add(a);
        previousHeld = Set.copyOf(held);
        return new Frame(Set.copyOf(held), Set.copyOf(pressed),
                Set.copyOf(released), move, moveSource);
    }

    /** Pause / focus loss across every source at once. */
    public void releaseAll() {
        touch.releaseAll();
        padKeys.releaseAllKeys();
        padKeys.onPadDisconnected();
        lastAnalogSource = Source.NONE;
    }
}
