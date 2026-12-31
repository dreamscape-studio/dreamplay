package com.dreamscape.dreamplay.core;
public final class GamepadCalibrationTest {
    static int passed, failed;
    static void check(String name, boolean cond) {
        if (cond) { passed++; } else { failed++; System.out.println("FAIL " + name); }
    }
    static void throwsIAE(String name, Runnable r) {
        try { r.run(); check(name + " (planted: must throw)", false); }
        catch (IllegalArgumentException e) { check(name, true); }
    }
    static void throwsISE(String name, Runnable r) {
        try { r.run(); check(name + " (planted: must throw)", false); }
        catch (IllegalStateException e) { check(name, true); }
    }
    static boolean close(double a, double b) { return Math.abs(a - b) < 1e-9; }

    public static void main(String[] args) {
        // presets + shaping
        GamepadCalibration.Profile def = GamepadCalibration.Profile.preset("pad-1", GamepadCalibration.Preset.DEFAULT);
        check("default inner", close(def.leftStick.inner, .12));
        check("inside deadzone -> 0", def.leftStick.shapeX(.10, def.curve) == 0.0);
        check("at outer -> 1", close(def.leftStick.shapeX(.95, def.curve), 1.0));
        check("beyond outer clamped -> 1", close(def.leftStick.shapeX(5.0, def.curve), 1.0));
        check("NaN live input -> 0", def.leftStick.shapeX(Double.NaN, def.curve) == 0.0);
        check("mid rescale", close(def.leftStick.shapeX(.535, GamepadCalibration.Curve.LINEAR), 0.5));
        check("sensitive curve boosts", def.leftStick.shapeX(.535, GamepadCalibration.Curve.SENSITIVE) > 0.5);
        check("precise curve dampens", close(def.leftStick.shapeX(.535, GamepadCalibration.Curve.PRECISE), 0.25));
        GamepadCalibration.Stick inv = new GamepadCalibration.Stick(.1, .9, true, false);
        check("invertX flips sign", inv.shapeX(.9, GamepadCalibration.Curve.LINEAR) == -1.0);
        check("trigger below threshold", def.shapeTrigger(.05, true) == 0.0 && !def.triggerPressed(.05, true));
        check("trigger full", close(def.shapeTrigger(1.0, true), 1.0) && def.triggerPressed(1.0, true));

        // planted invalid profiles: validation must fail closed
        throwsIAE("planted outer<=inner", () -> new GamepadCalibration.Stick(.5, .5, false, false));
        throwsIAE("planted inner>0.5", () -> new GamepadCalibration.Stick(.51, .9, false, false));
        throwsIAE("planted outer<0.5", () -> new GamepadCalibration.Stick(.1, .49, false, false));
        throwsIAE("planted outer>1", () -> new GamepadCalibration.Stick(.1, 1.01, false, false));
        throwsIAE("planted NaN inner", () -> new GamepadCalibration.Stick(Double.NaN, .9, false, false));
        throwsIAE("planted inf outer", () -> new GamepadCalibration.Stick(.1, Double.POSITIVE_INFINITY, false, false));
        throwsIAE("planted trigger>0.9", () -> new GamepadCalibration.Profile("p", inv, inv, .91, .1, GamepadCalibration.Curve.LINEAR));
        throwsIAE("planted bad controllerId", () -> GamepadCalibration.Profile.preset("bad id!", GamepadCalibration.Preset.DEFAULT));
        throwsIAE("planted empty controllerId", () -> GamepadCalibration.Profile.preset("", GamepadCalibration.Preset.DEFAULT));
        throwsIAE("planted null curve", () -> new GamepadCalibration.Profile("p", inv, inv, .1, .1, null));

        // Simple: presets + reset only
        GamepadCalibration.Store store = new GamepadCalibration.Store();
        GamepadCalibration.SimpleControls simple = new GamepadCalibration.SimpleControls(store);
        check("unknown controller reads DEFAULT unstored",
                simple.current("pad-9").equals(GamepadCalibration.Profile.preset("pad-9", GamepadCalibration.Preset.DEFAULT)) && !store.isStored("pad-9"));
        simple.applyPreset("pad-9", GamepadCalibration.Preset.SENSITIVE);
        check("simple sensitive applied", close(simple.current("pad-9").leftStick.inner, .05));
        simple.reset("pad-9");
        check("simple reset to default", simple.current("pad-9").equals(GamepadCalibration.Profile.preset("pad-9", GamepadCalibration.Preset.DEFAULT)));

        // Pro: numeric edit, invalid commit atomic
        GamepadCalibration.ProEditor pro = new GamepadCalibration.ProEditor(store, "pad-9");
        pro.leftInner = .15; pro.leftInvertY = true; pro.curve = GamepadCalibration.Curve.PRECISE;
        pro.commit();
        check("pro commit applied", close(store.get("pad-9").leftStick.inner, .15)
                && store.get("pad-9").leftStick.invertY && store.get("pad-9").curve == GamepadCalibration.Curve.PRECISE);
        GamepadCalibration.Profile before = store.get("pad-9");
        GamepadCalibration.ProEditor bad = new GamepadCalibration.ProEditor(store, "pad-9");
        bad.leftInner = .6; // planted invalid
        throwsIAE("planted pro invalid commit", bad::commit);
        check("pro invalid commit left store unchanged", store.get("pad-9").equals(before));

        // store cap
        GamepadCalibration.Store capped = new GamepadCalibration.Store();
        for (int i = 0; i < GamepadCalibration.Store.MAX_CONTROLLERS; i++) capped.put(GamepadCalibration.Profile.preset("c" + i, GamepadCalibration.Preset.DEFAULT));
        throwsISE("planted 17th controller", () -> capped.put(GamepadCalibration.Profile.preset("c16", GamepadCalibration.Preset.DEFAULT)));
        capped.put(GamepadCalibration.Profile.preset("c0", GamepadCalibration.Preset.PRECISE)); // replacing existing still allowed
        check("replace at cap allowed", capped.size() == GamepadCalibration.Store.MAX_CONTROLLERS);

        // export/import roundtrip + never auto-apply
        GamepadCalibration.Profile custom = new GamepadCalibration.Profile("pad-2", new GamepadCalibration.Stick(.08, .88, true, false),
                new GamepadCalibration.Stick(.18, .98, false, true), .07, .33, GamepadCalibration.Curve.SENSITIVE);
        String text = GamepadCalibration.exportProfile(custom);
        GamepadCalibration.Store store2 = new GamepadCalibration.Store();
        GamepadCalibration.PendingImport pending = GamepadCalibration.importProfile(text);
        check("import does NOT auto-apply", !store2.isStored("pad-2"));
        check("pending carries profile", pending.profile.equals(custom));
        GamepadCalibration.confirmPending(store2, pending);
        check("explicit confirm applies", store2.get("pad-2").equals(custom));
        throwsISE("planted double confirm", () -> GamepadCalibration.confirmPending(store2, pending));
        GamepadCalibration.PendingImport p2 = GamepadCalibration.importProfile(text.replace("pad-2", "pad-3"));
        GamepadCalibration.discardPending(p2);
        check("discard never applies", !store2.isStored("pad-3"));

        // planted bad imports
        throwsIAE("planted unknown version", () -> GamepadCalibration.importProfile(text.replace("version=1", "version=2")));
        throwsIAE("planted unknown key", () -> GamepadCalibration.importProfile(text + "evil=1\n"));
        throwsIAE("planted duplicate key", () -> GamepadCalibration.importProfile(text + "curve=LINEAR\n"));
        throwsIAE("planted missing key", () -> GamepadCalibration.importProfile(text.replace("curve=SENSITIVE\n", "")));
        throwsIAE("planted bad number", () -> GamepadCalibration.importProfile(text.replace("leftInner=0.08", "leftInner=abc")));
        throwsIAE("planted out-of-range import", () -> GamepadCalibration.importProfile(text.replace("leftInner=0.08", "leftInner=0.99")));
        throwsIAE("planted unknown curve import", () -> GamepadCalibration.importProfile(text.replace("SENSITIVE", "WILD")));
        throwsIAE("planted oversize import", () -> GamepadCalibration.importProfile(text + "x".repeat(5000)));
        throwsIAE("planted null import", () -> GamepadCalibration.importProfile(null));

        // wizard happy path
        GamepadCalibration.Store ws = new GamepadCalibration.Store();
        GamepadCalibration.Wizard w = new GamepadCalibration.Wizard(ws, "pad-w");
        check("wizard starts IDLE", w.state() == GamepadCalibration.WizardState.IDLE);
        w.cancel(); check("cancel in IDLE safe no-op", w.state() == GamepadCalibration.WizardState.IDLE);
        throwsISE("planted addSample in IDLE", () -> w.addSample(0, 0));
        throwsISE("planted save in IDLE", w::save);
        w.start();
        check("wizard SAMPLING", w.state() == GamepadCalibration.WizardState.SAMPLING);
        throwsISE("planted finish with no samples", w::finishSampling);
        check("still SAMPLING after failed finish", w.state() == GamepadCalibration.WizardState.SAMPLING);
        w.addSample(.03, .04); // magnitude .05
        w.addSample(.01, 0);
        GamepadCalibration.Profile reviewed = w.finishSampling();
        check("wizard REVIEW", w.state() == GamepadCalibration.WizardState.REVIEW);
        check("suggested inner = maxResting+.02", close(reviewed.leftStick.inner, .07));
        check("review not yet saved (no partial save)", !ws.isStored("pad-w"));
        w.save();
        check("wizard SAVED and stored", w.state() == GamepadCalibration.WizardState.SAVED && ws.get("pad-w").equals(reviewed));

        // wizard cancel paths: store untouched
        GamepadCalibration.Wizard w2 = new GamepadCalibration.Wizard(ws, "pad-x");
        w2.start(); w2.addSample(.4, 0); w2.cancel();
        check("cancel in SAMPLING -> DISCARDED, nothing stored",
                w2.state() == GamepadCalibration.WizardState.DISCARDED && !ws.isStored("pad-x"));
        GamepadCalibration.Wizard w3 = new GamepadCalibration.Wizard(ws, "pad-y");
        w3.start(); w3.addSample(.1, 0); w3.finishSampling(); w3.cancel();
        check("cancel in REVIEW -> DISCARDED, nothing stored",
                w3.state() == GamepadCalibration.WizardState.DISCARDED && !ws.isStored("pad-y"));
        throwsISE("planted save after discard", w3::save);
        w3.start(); check("restart after discard allowed", w3.state() == GamepadCalibration.WizardState.SAMPLING);
        throwsIAE("planted NaN sample", () -> w3.addSample(Double.NaN, 0));
        w3.cancel();

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
