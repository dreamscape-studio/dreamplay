package com.dreamscape.dreamplay.input;

import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.InputProfile.OneHanded;
import com.dreamscape.dreamplay.core.InputProfile.TouchControl;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Accessibility layout validation: checks the <em>effective</em> touch
 * layout (after scale / opacity / one-handed mirroring) against concrete
 * rules and reports problems instead of silently shipping an unusable
 * layout. Pure Java; screen size in dp comes from the Android layer.
 *
 * <p>Rules: minimum touch target 48 dp (WCAG / Material), controls fully
 * inside the safe area, no two controls overlapping so heavily that one
 * steals the other's taps, one-handed mode keeps every control inside the
 * reachable thumb zone of the chosen hand, and opacity never so low the
 * control effectively disappears when high contrast is on.
 */
public final class AccessibilityLayout {
    private AccessibilityLayout() {}

    public static final double MIN_TARGET_DP = 48;
    public static final double BASE_CONTROL_DP = 56; // diameter at scale 1
    public static final double MAX_OVERLAP_FRACTION = 0.35;

    public enum ProblemKind {
        TARGET_TOO_SMALL, OUTSIDE_SAFE_AREA, OVERLAP,
        OUTSIDE_THUMB_ZONE, TOO_FAINT_FOR_CONTRAST
    }

    public record Problem(ProblemKind kind, String controlId, String detail) {}

    /**
     * @param screenWidthDp  usable width in dp (after insets)
     * @param screenHeightDp usable height in dp
     * @param safeInsetFraction fraction kept clear on every edge (notch etc.)
     */
    public static List<Problem> validate(InputProfile profile, double screenWidthDp,
                                         double screenHeightDp, double safeInsetFraction) {
        Objects.requireNonNull(profile, "profile");
        if (!(screenWidthDp > 0) || !(screenHeightDp > 0))
            throw new IllegalArgumentException("screen size must be positive dp");
        if (!(safeInsetFraction >= 0 && safeInsetFraction < 0.25))
            throw new IllegalArgumentException("safeInsetFraction must be 0..0.25");
        List<TouchControl> controls = profile.effectiveTouchControls();
        var a = profile.accessibility();
        List<Problem> out = new ArrayList<>();

        for (TouchControl c : controls) {
            double diameterDp = BASE_CONTROL_DP * c.scale();
            if (diameterDp < MIN_TARGET_DP)
                out.add(new Problem(ProblemKind.TARGET_TOO_SMALL, c.id(),
                        Math.round(diameterDp) + " dp target is under the 48 dp minimum"));
            double radiusX = (diameterDp / 2) / screenWidthDp;
            double radiusY = (diameterDp / 2) / screenHeightDp;
            if (c.x() - radiusX < safeInsetFraction || c.x() + radiusX > 1 - safeInsetFraction
                    || c.y() - radiusY < safeInsetFraction
                    || c.y() + radiusY > 1 - safeInsetFraction)
                out.add(new Problem(ProblemKind.OUTSIDE_SAFE_AREA, c.id(),
                        "control crosses the safe-area inset"));
            if (a.oneHanded() != OneHanded.OFF) {
                // Thumb zone: chosen-hand half, lower 75% of the screen.
                boolean wrongSide = a.oneHanded() == OneHanded.LEFT ? c.x() > 0.62 : c.x() < 0.38;
                if (wrongSide || c.y() < 0.25)
                    out.add(new Problem(ProblemKind.OUTSIDE_THUMB_ZONE, c.id(),
                            "outside the " + a.oneHanded() + " thumb zone"));
            }
            if (a.highContrast() && c.opacity() < 0.6)
                out.add(new Problem(ProblemKind.TOO_FAINT_FOR_CONTRAST, c.id(),
                        "opacity " + c.opacity() + " defeats high contrast"));
        }

        for (int i = 0; i < controls.size(); i++) {
            for (int j = i + 1; j < controls.size(); j++) {
                TouchControl p = controls.get(i), q = controls.get(j);
                double rp = BASE_CONTROL_DP * p.scale() / 2 / screenWidthDp;
                double rq = BASE_CONTROL_DP * q.scale() / 2 / screenWidthDp;
                double d = Math.hypot(p.x() - q.x(), p.y() - q.y());
                double overlap = (rp + rq - d) / Math.min(rp, rq) / 2;
                if (d < rp + rq && overlap > MAX_OVERLAP_FRACTION)
                    out.add(new Problem(ProblemKind.OVERLAP, p.id(),
                            "overlaps " + q.id() + " by "
                                    + Math.round(overlap * 100) + "% of the smaller target"));
            }
        }
        return List.copyOf(out);
    }

    /** True when the layout is usable as-is for this screen. */
    public static boolean isUsable(InputProfile profile, double w, double h, double inset) {
        return validate(profile, w, h, inset).isEmpty();
    }

    /**
     * Smallest accessibility touchScale that lifts every control to the
     * 48 dp minimum (capped at the profile maximum 2.5). Lets the UI offer
     * one-tap "make targets big enough" instead of a dead-end warning.
     */
    public static double suggestedTouchScale(InputProfile profile) {
        Objects.requireNonNull(profile, "profile");
        double needed = profile.accessibility().touchScale();
        for (TouchControl c : profile.touchControls()) {
            double required = MIN_TARGET_DP / (BASE_CONTROL_DP * c.scale());
            needed = Math.max(needed, required);
        }
        return Math.min(2.5, Math.ceil(needed * 20) / 20.0); // round up to 0.05
    }
}
