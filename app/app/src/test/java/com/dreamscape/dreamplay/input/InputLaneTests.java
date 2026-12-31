package com.dreamscape.dreamplay.input;

import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.InputProfile.Accessibility;
import com.dreamscape.dreamplay.core.InputProfile.GameAction;
import com.dreamscape.dreamplay.core.InputProfile.GamepadButton;
import com.dreamscape.dreamplay.core.InputProfile.OneHanded;
import com.dreamscape.dreamplay.core.InputProfile.TouchControl;
import com.dreamscape.dreamplay.core.InputProfile.TouchKind;
import com.dreamscape.dreamplay.input.TouchEngine.Phase;
import com.dreamscape.dreamplay.input.TouchEngine.PointerEvent;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plain-main tests, one PASS/FAIL line per check, non-zero exit on failure. */
public final class InputLaneTests {
    private static int passed, failed;

    public static void main(String[] args) {
        touchTests();
        gamepadKeyboardTests();
        routerTests();
        hudTests();
        thermalBatteryTests();
        accessibilityTests();
        System.out.printf("RESULT %d passed, %d failed%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkThrows(String name, Runnable r) {
        try { r.run(); check(name, false); }
        catch (IllegalArgumentException | NullPointerException e) { check(name, true); }
    }

    private static InputProfile defaults() { return InputProfile.defaults("p1", "Default"); }

    private static void touchTests() {
        TouchEngine t = new TouchEngine(defaults());
        // btn-jump at (0.88, 0.74)
        Set<GameAction> changed = t.onPointer(new PointerEvent(0, Phase.DOWN, 0.88, 0.74, 1000));
        check("touch down on jump holds JUMP", t.heldActions().contains(GameAction.JUMP)
                && changed.contains(GameAction.JUMP));
        t.onPointer(new PointerEvent(1, Phase.DOWN, 0.78, 0.62, 1010)); // attack
        check("multi-touch holds JUMP+ATTACK", t.heldActions().containsAll(
                Set.of(GameAction.JUMP, GameAction.ATTACK)) && t.activePointers() == 2);
        t.onPointer(new PointerEvent(0, Phase.UP, 0.88, 0.74, 1100));
        check("release one keeps other", !t.heldActions().contains(GameAction.JUMP)
                && t.heldActions().contains(GameAction.ATTACK));
        // duplicate DOWN + unknown UP must not crash or double-hold
        t.onPointer(new PointerEvent(1, Phase.DOWN, 0.78, 0.62, 1110));
        t.onPointer(new PointerEvent(9, Phase.UP, 0.5, 0.5, 1120));
        check("duplicate/unknown pointer ignored", t.activePointers() == 1);
        // slide off button keeps hold until UP (forgiving)
        t.onPointer(new PointerEvent(1, Phase.MOVE, 0.1, 0.1, 1130));
        check("slide-off keeps hold", t.heldActions().contains(GameAction.ATTACK));
        t.releaseAll();
        check("releaseAll clears everything", t.heldActions().isEmpty()
                && t.activePointers() == 0 && t.stick().magnitude() == 0);

        // joystick: down at centre, drag right past deadzone
        TouchEngine j = new TouchEngine(defaults());
        j.onPointer(new PointerEvent(0, Phase.DOWN, 0.14, 0.72, 0));
        check("stick centred = zero", j.stick().magnitude() == 0);
        j.onPointer(new PointerEvent(0, Phase.MOVE, 0.14 + 0.085, 0.72, 16));
        check("stick full right = +1 x", Math.abs(j.stick().x() - 1.0) < 1e-9
                && Math.abs(j.stick().y()) < 1e-9);
        j.onPointer(new PointerEvent(0, Phase.MOVE, 0.14 + 0.005, 0.72, 32));
        check("stick inside deadzone = zero", j.stick().magnitude() == 0);
        j.onPointer(new PointerEvent(0, Phase.UP, 0.14, 0.72, 48));
        check("stick release recentres", j.stick().magnitude() == 0);
        // diagonal magnitude clamped to 1
        var diag = TouchEngine.applyDeadzone(1, 1, 0.12, 1.0);
        check("deadzone diagonal clamped", diag.magnitude() <= 1.0 + 1e-9 && diag.x() > 0.7);

        // sticky buttons toggle
        InputProfile stickyProfile = defaults().withAccessibility(new Accessibility(
                1.0, 0.85, false, false, OneHanded.OFF, true, 0.5, 0.12, 1.0, false));
        TouchEngine s = new TouchEngine(stickyProfile);
        s.onPointer(new PointerEvent(0, Phase.DOWN, 0.88, 0.74, 0));
        s.onPointer(new PointerEvent(0, Phase.UP, 0.88, 0.74, 100));
        check("sticky stays on after release", s.heldActions().contains(GameAction.JUMP));
        s.onPointer(new PointerEvent(0, Phase.DOWN, 0.88, 0.74, 200));
        s.onPointer(new PointerEvent(0, Phase.UP, 0.88, 0.74, 300));
        check("sticky second tap toggles off", !s.heldActions().contains(GameAction.JUMP));
        // CANCEL clears sticky (focus loss mid-hold)
        s.onPointer(new PointerEvent(0, Phase.DOWN, 0.88, 0.74, 400));
        s.onPointer(new PointerEvent(0, Phase.CANCEL, 0.88, 0.74, 500));
        check("cancel clears sticky", s.heldActions().isEmpty());

        checkThrows("planted: pointer outside screen rejected",
                () -> new PointerEvent(0, Phase.DOWN, 1.5, 0.5, 0));
        checkThrows("planted: negative pointer id rejected",
                () -> new PointerEvent(-1, Phase.DOWN, 0.5, 0.5, 0));
    }

    private static void gamepadKeyboardTests() {
        GamepadKeyboardEngine g = new GamepadKeyboardEngine(defaults());
        check("pad button before connect ignored", !g.onPadButton(GamepadButton.A, true)
                && g.padActions().isEmpty());
        g.onPadConnected();
        check("pad A press edge + JUMP", g.onPadButton(GamepadButton.A, true)
                && g.padActions().contains(GameAction.JUMP));
        check("pad A repeat is not an edge", !g.onPadButton(GamepadButton.A, true));
        g.onPadButton(GamepadButton.A, false);
        check("pad A release", g.padActions().isEmpty());

        // trigger hysteresis: 0.5 no, 0.6 yes, 0.45 stays, 0.3 releases
        check("trigger 0.50 below press threshold", !g.onPadTrigger(GamepadButton.RT, 0.50));
        check("trigger 0.60 presses", g.onPadTrigger(GamepadButton.RT, 0.60));
        check("trigger 0.45 holds (hysteresis)", !g.onPadTrigger(GamepadButton.RT, 0.45));
        g.onPadTrigger(GamepadButton.RT, 0.30);
        check("trigger 0.30 releases", g.padActions().isEmpty());
        checkThrows("planted: trigger >1 rejected", () -> g.onPadTrigger(GamepadButton.RT, 1.4));

        g.onPadSticks(0.05, 0.0, 0, 0);
        check("pad stick inside deadzone zero", g.leftStick().magnitude() == 0);
        g.onPadSticks(1, 0, 0, 0);
        check("pad stick full right", Math.abs(g.leftStick().x() - 1) < 1e-9);
        g.onPadButton(GamepadButton.X, true);
        g.onPadDisconnected();
        check("disconnect releases pad + sticks", g.padActions().isEmpty()
                && g.leftStick().magnitude() == 0 && !g.padConnected());

        // keyboard: fresh edge, repeat suppression, modifiers, stuck sweep
        check("key W fresh edge", g.onKey("W", true, false, 0)
                && g.keyboardActions().contains(GameAction.MOVE_UP));
        check("key W auto-repeat not an edge", !g.onKey("W", true, true, 500));
        g.onKey("SHIFT_LEFT", true, false, 600);
        check("modifier tracked + RUN bound", g.modifiers().contains("SHIFT_LEFT")
                && g.keyboardActions().contains(GameAction.RUN));
        check("unbound key no edge, no crash", !g.onKey("F9", true, false, 700));
        Set<String> stuck = g.sweepStuckKeys(700 + GamepadKeyboardEngine.STUCK_KEY_MS + 1);
        check("stuck-key watchdog releases lost UP", stuck.contains("W")
                && g.keyboardActions().isEmpty() && g.modifiers().isEmpty());
        g.onKey("D", true, false, 100_000);
        g.releaseAllKeys();
        check("focus loss releases keys", g.keyboardActions().isEmpty());
    }

    private static void routerTests() {
        InputRouter r = new InputRouter(defaults());
        var f0 = r.poll();
        check("router idle frame empty", f0.held().isEmpty() && f0.move().magnitude() == 0
                && f0.moveSource() == InputRouter.Source.NONE);
        r.padKeys().onKey("W", true, false, 0);
        r.padKeys().onKey("D", true, false, 0);
        var f1 = r.poll();
        check("W+D diagonal normalized", Math.abs(f1.move().magnitude() - 1) < 1e-9
                && f1.move().x() > 0.7 && f1.move().y() < -0.7
                && f1.moveSource() == InputRouter.Source.KEYBOARD);
        check("pressed edges reported once", f1.pressed().contains(GameAction.MOVE_UP));
        var f2 = r.poll();
        check("held persists, edges do not repeat", f2.pressed().isEmpty()
                && f2.held().contains(GameAction.MOVE_UP));
        r.padKeys().onKey("W", false, false, 100);
        r.padKeys().onKey("D", false, false, 100);
        var f3 = r.poll();
        check("released edges reported", f3.released().contains(GameAction.MOVE_UP)
                && f3.held().isEmpty());

        // analog touch stick surfaces digital direction + wins over keys
        r.touch().onPointer(new PointerEvent(0, Phase.DOWN, 0.14, 0.72, 200));
        r.touch().onPointer(new PointerEvent(0, Phase.MOVE, 0.14 + 0.085, 0.72, 216));
        r.noteAnalogActivity(InputRouter.Source.TOUCH);
        r.padKeys().onKey("A", true, false, 216); // opposite key held too
        var f4 = r.poll();
        check("touch stick wins movement + digital RIGHT",
                f4.moveSource() == InputRouter.Source.TOUCH && f4.move().x() > 0.9
                && f4.held().contains(GameAction.MOVE_RIGHT));
        r.releaseAll();
        var f5 = r.poll();
        check("router releaseAll empties frame", f5.held().isEmpty()
                && f5.move().magnitude() == 0);
    }

    private static void hudTests() {
        HudModel hud = new HudModel(60);
        check("no frames = no fps line",
                hud.lines(HudModel.Settings.full(HudModel.Language.EN),
                        HudModel.Sensors.unknown(), 0).isEmpty());
        long t = 0;
        for (int i = 0; i <= 120; i++) { hud.onFrame(t); t += 16; } // ~62.5 fps
        var st = hud.stats();
        check("measured fps from intervals", st.fps() > 60 && st.fps() < 65
                && st.frames() == 120 && st.jankFrames() == 0);
        // inject stutter: 100 ms frames
        for (int i = 0; i < 5; i++) { t += 100; hud.onFrame(t); }
        var st2 = hud.stats();
        check("jank counted, 1% low exposes stutter", st2.jankFrames() == 5
                && st2.onePercentLowFps() < 20 && st2.p99FrameMs() >= 100);
        // pause gap (>1s) is not a frame
        int before = hud.stats().frames();
        hud.onFrame(t + 5000);
        check("pause gap ignored", hud.stats().frames() == before);
        hud.onFrame(t + 4000); // out of order
        check("out-of-order frame ignored", hud.stats().frames() == before);

        var sensors = new HudModel.Sensors(43, 72, false, 1800, 9);
        List<String> en = hud.lines(HudModel.Settings.full(HudModel.Language.EN), sensors, 10_000);
        check("HUD EN lines complete", en.size() == 6 && en.get(0).startsWith("FPS")
                && en.stream().anyMatch(l -> l.contains("43°C"))
                && en.stream().anyMatch(l -> l.contains("72%")));
        List<String> cached = hud.lines(HudModel.Settings.full(HudModel.Language.EN),
                new HudModel.Sensors(99, 1, false, 1, 1), 10_100);
        check("HUD refresh throttled (cached)", cached.equals(en));
        List<String> ar = hud.lines(HudModel.Settings.full(HudModel.Language.AR), sensors, 11_000);
        check("HUD AR labels, digits stay digits",
                ar.stream().anyMatch(l -> l.contains("الحرارة") && l.contains("43"))
                && ar.stream().anyMatch(l -> l.contains("البطارية") && l.contains("72")));
        List<String> unknown = hud.lines(HudModel.Settings.full(HudModel.Language.EN),
                HudModel.Sensors.unknown(), 12_000);
        check("unknown sensors omitted, not zeroed", unknown.size() == 2);
        checkThrows("planted: battery 140 rejected",
                () -> new HudModel.Sensors(40, 140, false, 0, 0));
        checkThrows("planted: textScale 5 rejected", () -> new HudModel.Settings(
                true, true, true, true, true, true, HudModel.Language.EN, 5, 250));
    }

    private static void thermalBatteryTests() {
        ThermalBatteryGuard g = new ThermalBatteryGuard();
        var r0 = g.onSample(0, 36, 90, false);
        check("normal temp = NORMAL/NONE", r0.level() == ThermalBatteryGuard.Level.NORMAL
                && r0.advice() == ThermalBatteryGuard.Advice.NONE);
        // brief spike to HOT must not escalate (sustain window)
        g.onSample(1_000, 46, 90, false);
        var spike = g.onSample(5_000, 36, 90, false);
        check("brief heat spike does not escalate",
                spike.level() == ThermalBatteryGuard.Level.NORMAL);
        // sustained HOT escalates after 20 s
        g.onSample(10_000, 46, 90, false);
        var notYet = g.onSample(25_000, 46, 90, false);
        check("hot not yet sustained stays NORMAL",
                notYet.level() == ThermalBatteryGuard.Level.NORMAL);
        var hot = g.onSample(31_000, 46, 90, false);
        check("sustained hot escalates + advice", hot.level() == ThermalBatteryGuard.Level.HOT
                && hot.advice() == ThermalBatteryGuard.Advice.LOWER_RESOLUTION_AND_CAP_FPS);
        // hysteresis: 44C is below HOT entry but above exit (43) -> stays HOT
        var hyst = g.onSample(90_000, 44, 90, false);
        check("hysteresis holds HOT at 44C", hyst.level() == ThermalBatteryGuard.Level.HOT);
        check("same advice not repeated in cooldown",
                hyst.advice() == ThermalBatteryGuard.Advice.NONE);
        // cool below exit, sustained -> back down (to WARM at 42)
        g.onSample(100_000, 42, 90, false);
        var cooled = g.onSample(125_000, 42, 90, false);
        check("sustained cooling de-escalates to WARM",
                cooled.level() == ThermalBatteryGuard.Level.WARM);
        // CRITICAL is immediate
        var crit = g.onSample(126_000, 49, 90, false);
        check("critical immediate + pause advice",
                crit.level() == ThermalBatteryGuard.Level.CRITICAL
                && crit.advice() == ThermalBatteryGuard.Advice.PAUSE_AND_COOL);
        // unknown temp holds level, never clears alarm
        var unk = g.onSample(127_000, Double.NaN, -1, false);
        check("unknown temp holds CRITICAL", unk.level() == ThermalBatteryGuard.Level.CRITICAL);

        // battery advice + regression drain: 100% -> 90% over 1 h = 10%/h
        ThermalBatteryGuard b = new ThermalBatteryGuard();
        ThermalBatteryGuard.Reading last = null;
        for (int i = 0; i <= 10; i++)
            last = b.onSample(i * 360_000L, 35, 100 - i, false);
        check("regression drain ~10%/h", Math.abs(last.drainPercentPerHour() - 10) < 0.5);
        check("minutes remaining ~540 at 90%", Math.abs(last.minutesRemaining() - 540) < 30);
        var low = b.onSample(3_700_000, 35, 18, false);
        check("low battery advice", low.advice() == ThermalBatteryGuard.Advice.PLUG_IN_SOON);
        var critBatt = b.onSample(3_800_000, 35, 8, false);
        check("critical battery escalates advice",
                critBatt.advice() == ThermalBatteryGuard.Advice.SAVE_AND_PLUG_IN);
        var charging = b.onSample(3_900_000, 35, 8, true);
        check("charging clears battery advice",
                charging.advice() == ThermalBatteryGuard.Advice.NONE);
        checkThrows("planted: battery 101 rejected", () -> b.onSample(0, 35, 101, false));
    }

    private static void accessibilityTests() {
        // Core default layout on 800x360 dp: menu button fixed to scale 1.0
        // inside the safe area, so the whole default layout must be clean.
        List<AccessibilityLayout.Problem> problems =
                AccessibilityLayout.validate(defaults(), 800, 360, 0.02);
        System.out.println("INFO core-default problems: " + problems);
        check("core default: layout clean on 800x360", problems.isEmpty());
        // Corrected layout (menu scale 1.0, moved inside safe area) is usable.
        InputProfile corrected = new InputProfile("fixed", "Fixed",
                List.of(new TouchControl("stick-left", TouchKind.JOYSTICK, null, 0.14, 0.72, 1.0, 0.85),
                        new TouchControl("btn-jump", TouchKind.BUTTON, GameAction.JUMP, 0.88, 0.74, 1.0, 0.85),
                        new TouchControl("btn-attack", TouchKind.BUTTON, GameAction.ATTACK, 0.78, 0.62, 1.0, 0.85),
                        new TouchControl("btn-interact", TouchKind.BUTTON, GameAction.INTERACT, 0.93, 0.56, 0.9, 0.85),
                        new TouchControl("btn-menu", TouchKind.BUTTON, GameAction.MENU, 0.93, 0.14, 1.0, 0.85)),
                Map.of(), Map.of(), Accessibility.defaults());
        check("corrected layout usable on 800x360",
                AccessibilityLayout.isUsable(corrected, 800, 360, 0.02));

        // Tiny controls -> TARGET_TOO_SMALL + suggested scale fixes it
        InputProfile tiny = new InputProfile("tiny", "Tiny",
                List.of(new TouchControl("btn-jump", TouchKind.BUTTON,
                        GameAction.JUMP, 0.85, 0.7, 0.5, 0.85)),
                Map.of(), Map.of(), Accessibility.defaults());
        var tinyProblems = AccessibilityLayout.validate(tiny, 800, 360, 0.02);
        check("planted: 28dp target flagged", tinyProblems.stream().anyMatch(
                p -> p.kind() == AccessibilityLayout.ProblemKind.TARGET_TOO_SMALL));
        double suggested = AccessibilityLayout.suggestedTouchScale(tiny);
        check("suggested scale lifts target to >=48dp",
                56 * 0.5 * suggested >= 48 && suggested <= 2.5);

        // Overlapping controls flagged
        InputProfile overlap = new InputProfile("ov", "Overlap",
                List.of(new TouchControl("a", TouchKind.BUTTON, GameAction.JUMP, 0.85, 0.7, 1.4, 0.85),
                        new TouchControl("b", TouchKind.BUTTON, GameAction.ATTACK, 0.86, 0.7, 1.4, 0.85)),
                Map.of(), Map.of(), Accessibility.defaults());
        check("planted: heavy overlap flagged",
                AccessibilityLayout.validate(overlap, 800, 360, 0.02).stream()
                        .anyMatch(p -> p.kind() == AccessibilityLayout.ProblemKind.OVERLAP));

        // Edge control crosses safe area
        InputProfile edge = new InputProfile("edge", "Edge",
                List.of(new TouchControl("a", TouchKind.BUTTON, GameAction.JUMP, 0.99, 0.5, 1.0, 0.85)),
                Map.of(), Map.of(), Accessibility.defaults());
        check("planted: edge-clipped control flagged",
                AccessibilityLayout.validate(edge, 800, 360, 0.02).stream()
                        .anyMatch(p -> p.kind() == AccessibilityLayout.ProblemKind.OUTSIDE_SAFE_AREA));

        // One-handed left: right-side jump is outside thumb zone after mirroring?
        // effectiveTouchControls mirrors x for LEFT, so default layout should fit left.
        InputProfile leftHand = defaults().withAccessibility(new Accessibility(
                1.0, 0.85, false, false, OneHanded.LEFT, false, 0.5, 0.12, 1.0, false));
        var leftProblems = AccessibilityLayout.validate(leftHand, 800, 360, 0.02);
        check("one-handed LEFT mirrors into thumb zone (menu top still flagged)",
                leftProblems.stream().anyMatch(
                        p -> p.kind() == AccessibilityLayout.ProblemKind.OUTSIDE_THUMB_ZONE
                                && p.controlId().equals("btn-menu"))
                && leftProblems.stream().noneMatch(
                        p -> p.kind() == AccessibilityLayout.ProblemKind.OUTSIDE_THUMB_ZONE
                                && p.controlId().equals("btn-jump")));

        // High contrast + faint opacity flagged
        InputProfile faint = defaults().withAccessibility(new Accessibility(
                1.0, 0.3, true, false, OneHanded.OFF, false, 0.5, 0.12, 1.0, false));
        check("planted: faint + high contrast flagged",
                AccessibilityLayout.validate(faint, 800, 360, 0.02).stream()
                        .anyMatch(p -> p.kind()
                                == AccessibilityLayout.ProblemKind.TOO_FAINT_FOR_CONTRAST));
        checkThrows("planted: zero screen rejected",
                () -> AccessibilityLayout.validate(defaults(), 0, 360, 0.02));
    }
}
