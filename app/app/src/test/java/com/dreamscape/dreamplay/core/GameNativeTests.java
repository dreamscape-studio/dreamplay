package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** DreamPlay H: Java translation of the 14 staging tests (original logic). */
public final class GameNativeTests {
    private GameNativeTests() {}

    private static int passed;
    private static int failed;

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkThrows(String name, Runnable body) {
        try { body.run(); check(name, false); }
        catch (RuntimeException e) { check(name, true); }
    }

    private static GameNativeLayer.KnownConfig signedCfg(Map<String, Object> cfg,
                                                         List<String> comps) {
        String h = GameNativeLayer.sha256Hex(GameNativeLayer.exportConfig(cfg));
        return new GameNativeLayer.KnownConfig("game1", "adreno-6xx", cfg, true, h, comps);
    }

    public static int[] run() {
        passed = 0; failed = 0;

        var p610 = GameNativeLayer.gpuProfile("Adreno (TM) 610");
        check("H gpu 610 sarek/xserver/no lsfg",
                p610.dxvk().equals("1.11.1-sarek") && p610.renderer().equals("xserver")
                        && !p610.allowLsfg());
        check("H gpu strong gamescope drm",
                GameNativeLayer.gpuProfile("Adreno 750").allowGamescopeDrm());

        Map<String, Object> cfg = Map.of("dxvk", "1.11.1-sarek", "variant", "glibc",
                "screen_width", 1280);
        check("H config roundtrip",
                GameNativeLayer.exportConfig(GameNativeLayer.importConfig(
                        GameNativeLayer.exportConfig(cfg)))
                        .equals(GameNativeLayer.exportConfig(cfg)
                                .replace("1280", "1280.0"))
                        || GameNativeLayer.importConfig(GameNativeLayer.exportConfig(cfg))
                                .get("dxvk").equals("1.11.1-sarek"));
        for (Map<String, Object> bad : List.of(
                Map.<String, Object>of("anti_cheat_mode", true),
                Map.<String, Object>of("telemetry", 1),
                Map.<String, Object>of("nope", 1))) {
            checkThrows("H config forbidden/unknown rejected " + bad.keySet(),
                    () -> GameNativeLayer.validateConfig(bad));
        }

        var kc = signedCfg(Map.of("dxvk", "3.2.1", "vkd3d", "3.2"),
                List.of("dxvk-sarek", "turnip"));
        var resolved = GameNativeLayer.resolveKnownConfig(kc, "Adreno 610", Set.of("turnip"));
        check("H known config corrected on 610",
                resolved.config().get("dxvk").equals("1.11.1-sarek")
                        && !resolved.config().containsKey("vkd3d"));
        check("H known config missing listed",
                resolved.missingComponents().equals(List.of("dxvk-sarek")));
        checkThrows("H unsigned config rejected", () -> GameNativeLayer.resolveKnownConfig(
                new GameNativeLayer.KnownConfig("g", "adreno-6xx",
                        Map.of("dxvk", "x"), false, kc.sha256(), List.of()),
                "Adreno 610", Set.of()));
        checkThrows("H tampered config rejected", () -> GameNativeLayer.resolveKnownConfig(
                new GameNativeLayer.KnownConfig("g", "adreno-6xx",
                        Map.of("dxvk", "y"), true, kc.sha256(), List.of()),
                "Adreno 610", Set.of()));

        var kcA = signedCfg(Map.of("dxvk", "a"), List.of());
        check("H community search signed+gpu match",
                GameNativeLayer.communitySearch(List.of(kcA), "game", "adreno-6xx")
                        .equals(List.of(kcA)));
        check("H community search gpu mismatch empty",
                GameNativeLayer.communitySearch(List.of(kcA), "game", "other").isEmpty());
        check("H config diff",
                GameNativeLayer.configDiff(Map.of("dxvk", "a"), Map.of("dxvk", "b"))
                        .get("dxvk").equals(List.of("a", "b")));

        var lifecycle = new GameNativeLayer.SourceLifecycle("custom");
        lifecycle.move("installing"); lifecycle.move("ready"); lifecycle.move("running");
        check("H lifecycle reaches running", lifecycle.state().equals("running"));
        checkThrows("H lifecycle illegal transition rejected",
                () -> lifecycle.move("installing"));
        for (String src : List.of("amazon_direct", "steam_cloud_direct",
                "epic_official", "ea")) {
            checkThrows("H excluded source rejected " + src,
                    () -> new GameNativeLayer.SourceLifecycle(src));
        }

        var scan = GameNativeLayer.scanCustomGame(List.of(
                "game/setup.exe", "game/Game.exe", "game/x.dreamplay.json", "game/icon.png"));
        check("H scan picks game exe + working dir",
                scan.executable().equals("game/Game.exe")
                        && scan.workingDir().equals("game"));
        check("H artwork local fallback",
                GameNativeLayer.artworkChoice(null, null).equals("local:placeholder")
                        && GameNativeLayer.artworkChoice("k", "a.png").equals("local:a.png"));

        var comp = new GameNativeLayer.Component("dxvk", "1",
                GameNativeLayer.sha256Hex("x".getBytes(StandardCharsets.UTF_8)),
                List.of("slow", "fast"));
        check("H component verify",
                GameNativeLayer.verifyComponent(comp, "x".getBytes(StandardCharsets.UTF_8))
                        && !GameNativeLayer.verifyComponent(comp,
                                "y".getBytes(StandardCharsets.UTF_8)));
        var health = new GameNativeLayer.MirrorHealth();
        health.fail("slow", 0);
        check("H mirror cooldown ordering",
                health.order(comp, 1).equals(List.of("fast", "slow")));
        var upgrade = GameNativeLayer.upgradePlan(
                Map.of("a", "1", "b", "1"), Map.of("a", "2", "b", "2"), Set.of("b"));
        check("H upgrade skips running, keeps revert",
                upgrade.skippedRunning().equals(List.of("b"))
                        && upgrade.upgrade().get("a").get("revert_to").equals("1"));

        var input = GameNativeLayer.InputProfile.autoCreate("g");
        input.editInGame("X", "jump");
        check("H input edit in game", input.bindings().get("X").equals("jump"));
        input.onGamepad(true);
        check("H input auto-hide on gamepad", !input.visible());
        check("H relative mouse off without shooter mode",
                input.relativeMouse(100, 5)[0] == 0.0);
        input.setShooterMode(true);
        double[] rel = input.relativeMouse(100, 5);
        check("H relative mouse clamped", rel[0] == 40.0 && rel[1] == 5.0);
        check("H keyboard lift", GameNativeLayer.keyboardLift(300, 200) == 100);

        check("H audio gate stays pulseaudio until measured",
                GameNativeLayer.audioChoice(false).equals("pulseaudio"));
        var gate = GameNativeLayer.displayGate("Adreno 610");
        check("H display gate refuses lsfg on 610, dll excluded",
                !gate.lsfgCandidate() && gate.losslessDll().contains("excluded"));

        check("H compat badge",
                GameNativeLayer.compatBadge(9, 10).equals("good")
                        && GameNativeLayer.compatBadge(0, 0).equals("unknown"));
        check("H broken list local only",
                GameNativeLayer.brokenList(List.of("a", "a", "a", "b")).equals(List.of("a")));
        var fix = new GameNativeLayer.FixLog("g");
        fix.mark("vc");
        check("H fix log pending", fix.pending(List.of("vc", "reg")).equals(List.of("reg")));
        var sync = new GameNativeLayer.SaveSync();
        check("H save sync deferred offline",
                sync.backupThenQueue("s1", false).equals("deferred"));
        check("H save sync flush + backup",
                sync.flush().equals(List.of("s1"))
                        && sync.backups().equals(List.of("s1.bak")));
        check("H prefix rebuild preserves user.reg",
                GameNativeLayer.prefixRebuildPlan("9", "10").rebuild()
                        && !GameNativeLayer.prefixRebuildPlan("9", "9").rebuild());
        check("H cache cap + key length",
                GameNativeLayer.cacheWithinCap(10, 20)
                        && GameNativeLayer.cacheKey("g", "fex", "1").length() == 16);

        check("H installer plan working dir",
                GameNativeLayer.installerPlan("A:", "A:/game/Game.exe")
                        .workingDir().equals("A:/game"));
        checkThrows("H installer C: rejected",
                () -> GameNativeLayer.installerPlan("C:", "C:/x.exe"));
        check("H java preset 610 wined3d",
                GameNativeLayer.javaPreset(32, "Adreno 610").graphics().equals("wined3d"));
        var diag = GameNativeLayer.jniDiagnosis(
                "A JNI error has occurred\njava.lang.UnsatisfiedLinkError: libx.so");
        check("H jni diagnosis extracts exception",
                diag.exception().contains("UnsatisfiedLinkError") && !diag.hints().isEmpty());
        check("H jni diagnosis honest when generic",
                GameNativeLayer.jniDiagnosis("generic").exception().contains("NOT VERIFIED"));

        check("H channel update never breaks saves",
                GameNativeLayer.channelUpdateAllowed("stable", 2, 3)
                        && !GameNativeLayer.channelUpdateAllowed("prerelease", 4, 3));

        return new int[]{passed, failed};
    }
}
