package com.dreamscape.dreamplay.input;

import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.InputProfile.GameAction;
import com.dreamscape.dreamplay.core.InputProfile.TouchControl;
import com.dreamscape.dreamplay.core.InputProfile.TouchKind;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runtime touch engine: turns raw pointer events into game actions.
 * Pure Java; the Android layer forwards MotionEvent pointers (id, x/y as
 * screen fractions, phase, timestamp) and renders {@code effective} controls.
 *
 * <p>Rules that matter on a real phone:
 * <ul>
 *   <li>Multi-touch: each pointer owns at most one control; a control is
 *       held while any pointer holds it (reference counted).</li>
 *   <li>Joystick: floating origin at touch-down inside its zone, radial
 *       deadzone + sensitivity from accessibility, magnitude clamped to 1.</li>
 *   <li>Sticky buttons toggle on press instead of requiring a hold.</li>
 *   <li>Cancel / focus loss releases everything — no stuck JUMP after a
 *       notification shade swipe.</li>
 *   <li>Unknown pointer ids and out-of-order phases are ignored, never crash.</li>
 * </ul>
 */
public final class TouchEngine {

    public enum Phase { DOWN, MOVE, UP, CANCEL }

    /** One raw pointer event. x/y are screen fractions 0..1. */
    public record PointerEvent(int pointerId, Phase phase, double x, double y, long epochMilli) {
        public PointerEvent {
            if (pointerId < 0) throw new IllegalArgumentException("pointerId must be >= 0");
            Objects.requireNonNull(phase, "phase");
            if (!(x >= 0 && x <= 1) || !(y >= 0 && y <= 1))
                throw new IllegalArgumentException("pointer position must be within 0..1");
            if (epochMilli < 0) throw new IllegalArgumentException("epochMilli must be >= 0");
        }
    }

    /** Analog stick output, each axis -1..1, magnitude &lt;= 1. */
    public record StickVector(double x, double y) {
        public static final StickVector ZERO = new StickVector(0, 0);
        public double magnitude() { return Math.hypot(x, y); }
    }

    private static final double BASE_RADIUS = 0.055; // fraction of screen width at scale 1
    private static final double STICK_RADIUS = 0.085;

    private final List<TouchControl> controls;
    private final InputProfile.Accessibility accessibility;
    private final Map<Integer, String> pointerOwner = new HashMap<>(); // pointerId -> control id
    private final Map<String, Integer> holdCount = new HashMap<>();    // control id -> pointers
    private final Set<GameAction> stickyOn = EnumSet.noneOf(GameAction.class);
    private double stickOriginX, stickOriginY;
    private Integer stickPointer;
    private StickVector stick = StickVector.ZERO;
    private long lastEventMilli = -1;
    private long lastActionLatencyMs = -1;

    public TouchEngine(InputProfile profile) {
        Objects.requireNonNull(profile, "profile");
        this.controls = profile.effectiveTouchControls();
        this.accessibility = profile.accessibility();
    }

    /** Feed one pointer event; returns actions whose held-state changed. */
    public Set<GameAction> onPointer(PointerEvent e) {
        Objects.requireNonNull(e, "event");
        Set<GameAction> before = heldActions();
        long start = e.epochMilli();
        switch (e.phase()) {
            case DOWN -> onDown(e);
            case MOVE -> onMove(e);
            case UP -> onUp(e, false);
            case CANCEL -> onUp(e, true);
        }
        lastEventMilli = e.epochMilli();
        Set<GameAction> after = heldActions();
        if (!before.equals(after)) lastActionLatencyMs = Math.max(0, e.epochMilli() - start);
        Set<GameAction> changed = EnumSet.noneOf(GameAction.class);
        for (GameAction a : after) if (!before.contains(a)) changed.add(a);
        for (GameAction a : before) if (!after.contains(a)) changed.add(a);
        return Set.copyOf(changed);
    }

    private void onDown(PointerEvent e) {
        if (pointerOwner.containsKey(e.pointerId())) return; // duplicate DOWN: ignore
        TouchControl hit = hitTest(e.x(), e.y());
        if (hit == null) return;
        pointerOwner.put(e.pointerId(), hit.id());
        holdCount.merge(hit.id(), 1, Integer::sum);
        if (hit.kind() == TouchKind.JOYSTICK || hit.kind() == TouchKind.DPAD) {
            stickPointer = e.pointerId();
            stickOriginX = e.x();
            stickOriginY = e.y();
            updateStick(e.x(), e.y());
        } else if (accessibility.stickyButtons() && hit.action() != null) {
            if (!stickyOn.remove(hit.action())) stickyOn.add(hit.action());
        }
    }

    private void onMove(PointerEvent e) {
        if (stickPointer != null && stickPointer == e.pointerId()) updateStick(e.x(), e.y());
        // Buttons keep their owner even if the finger slides off (forgiving),
        // matching how mobile games behave; release happens on UP.
    }

    private void onUp(PointerEvent e, boolean cancel) {
        String owner = pointerOwner.remove(e.pointerId());
        if (owner == null) return;
        holdCount.compute(owner, (k, v) -> v == null || v <= 1 ? null : v - 1);
        if (stickPointer != null && stickPointer == e.pointerId()) {
            stickPointer = null;
            stick = StickVector.ZERO;
        }
        if (cancel) stickyOn.clear();
    }

    /** Focus loss / pause: release every pointer and sticky toggle. */
    public void releaseAll() {
        pointerOwner.clear();
        holdCount.clear();
        stickyOn.clear();
        stickPointer = null;
        stick = StickVector.ZERO;
    }

    private void updateStick(double x, double y) {
        double dx = (x - stickOriginX) / STICK_RADIUS;
        double dy = (y - stickOriginY) / STICK_RADIUS;
        stick = applyDeadzone(dx, dy, accessibility.stickDeadzone(),
                accessibility.stickSensitivity());
    }

    /** Radial deadzone with rescaling so output starts at 0 past the zone. */
    public static StickVector applyDeadzone(double dx, double dy, double deadzone,
                                            double sensitivity) {
        double mag = Math.hypot(dx, dy);
        if (mag <= deadzone || mag == 0) return StickVector.ZERO;
        double scaled = Math.min(1.0, (mag - deadzone) / (1.0 - deadzone) * sensitivity);
        return new StickVector(dx / mag * scaled, dy / mag * scaled);
    }

    /** Nearest control whose (scaled) radius contains the point, else null. */
    public TouchControl hitTest(double x, double y) {
        TouchControl best = null;
        double bestDist = Double.MAX_VALUE;
        for (TouchControl c : controls) {
            double radius = (c.kind() == TouchKind.JOYSTICK || c.kind() == TouchKind.DPAD
                    ? STICK_RADIUS : BASE_RADIUS) * c.scale();
            double d = Math.hypot(x - c.x(), y - c.y());
            if (d <= radius && d < bestDist) { best = c; bestDist = d; }
        }
        return best;
    }

    /** Actions currently held by touch (held pointers + sticky toggles). */
    public Set<GameAction> heldActions() {
        Set<GameAction> out = EnumSet.noneOf(GameAction.class);
        for (TouchControl c : controls)
            if (c.action() != null && holdCount.getOrDefault(c.id(), 0) > 0
                    && !accessibility.stickyButtons())
                out.add(c.action());
        out.addAll(stickyOn);
        return Set.copyOf(out);
    }

    public StickVector stick() { return stick; }
    public int activePointers() { return pointerOwner.size(); }
    public long lastEventMilli() { return lastEventMilli; }
    /** Event-to-action latency of the last state change, -1 if none yet. */
    public long lastActionLatencyMs() { return lastActionLatencyMs; }
    public List<TouchControl> controls() { return controls; }
}
