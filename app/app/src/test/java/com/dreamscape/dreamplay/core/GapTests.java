package com.dreamscape.dreamplay.core;

import java.util.List;

/**
 * Regression tests for the five core gaps found by the compat lane
 * (LEGAL-COMPAT-TESTS.md findings 1-5, 2026-12-30) plus finding 6.
 * Each check fails on the pre-fix core.
 */
public final class GapTests {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    public static int[] run() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        DeviceProfile strong = DeviceProfile.fromProbes("Adreno 750", "1.3", 12288, 36, 90, false);

        // Gap 1: DX8 routes to DX9 preset / DXVK-Sarek and records directX=8.
        SmartSetup.SetupPlan dx8 = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "dx8-game", "DX8 Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 8, 0));
        check("GAP1 DX8 playable on A74", dx8.playable());
        check("GAP1 DX8 uses DX9 preset", dx8.preset() == Preset.DX9);
        check("GAP1 DX8 graphics path is DXVK-Sarek",
                dx8.profile().graphicsPath() == GraphicsPath.DXVK_SAREK);
        check("GAP1 DX8 profile records directX=8", dx8.profile().directX() == 8);
        SmartSetup.SetupPlan dx10 = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "dx10-game", "DX10 Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 10, 0));
        check("GAP1 DX10 profile records directX=10", dx10.profile().directX() == 10);

        // Gap 2: DirectDraw/DX7 may use DXVK-Sarek (D7VK) on Adreno+Vulkan1.1;
        // legacy/modern DXVK still refused for DX7; Sarek DX7 refused off-Adreno.
        CompatProfile ddrawSarek = new CompatProfile("ddraw", "DDraw", Preset.DIRECT_DRAW,
                Engine.BOX64, GraphicsPath.DXVK_SAREK, 7, 800, 600, 30, 0, "");
        boolean valid = true;
        try { ddrawSarek.validateForDevice(a74); } catch (RuntimeException e) { valid = false; }
        check("GAP2 Sarek/D7VK DX7 profile valid on A74", valid);
        check("GAP2 A74 allows Sarek for DX7", a74.allowsGraphicsPath(GraphicsPath.DXVK_SAREK, 7));
        check("GAP2 A74 still refuses DXVK-legacy for DX7",
                !a74.allowsGraphicsPath(GraphicsPath.DXVK_LEGACY, 7));
        check("GAP2 A74 still refuses modern DXVK for DX7",
                !a74.allowsGraphicsPath(GraphicsPath.DXVK_MODERN, 7));
        DeviceProfile mali = DeviceProfile.fromProbes("Mali-G52", "1.1", 6144, 36, 80, false);
        check("GAP2 Sarek DX7 refused on Mali (WineD3D there)",
                !mali.allowsGraphicsPath(GraphicsPath.DXVK_SAREK, 7));
        boolean legacyThrew = false;
        try {
            new CompatProfile("x", "X", null, Engine.BOX64, GraphicsPath.DXVK_LEGACY,
                    7, 800, 600, 30, 0, "");
        } catch (IllegalArgumentException e) { legacyThrew = true; }
        check("GAP2 PLANTED legacy DXVK DX7 profile still rejected", legacyThrew);
        // Fallback chain offers D7VK when WineD3D DirectDraw fails on Vulkan path.
        CompatProfile ddrawWine = CompatProfile.fromPreset("ddraw", "DDraw", Preset.DIRECT_DRAW);
        List<SmartSetup.FallbackStep> chain = SmartSetup.fallbackChain(ddrawWine,
                Diagnostics.diagnosePrimary("ddraw: failed to create Vulkan instance"),
                a74);
        check("GAP2 fallback chain offers Sarek/D7VK for DirectDraw",
                chain.stream().anyMatch(s -> s.profile().graphicsPath() == GraphicsPath.DXVK_SAREK));

        // Gap 3: median FPS (odd + even windows, empty).
        PerfMetrics.Stats odd = PerfMetrics.summarize(List.of(
                sample(0, 10), sample(1000, 30), sample(2000, 20)));
        check("GAP3 median FPS odd window = 20", odd.medianFps() == 20.0);
        PerfMetrics.Stats even = PerfMetrics.summarize(List.of(
                sample(0, 10), sample(1000, 20), sample(2000, 30), sample(3000, 60)));
        check("GAP3 median FPS even window = 25", even.medianFps() == 25.0);
        check("GAP3 median FPS empty window = 0",
                PerfMetrics.summarize(List.of()).medianFps() == 0.0);
        check("GAP3 median resists planted dips better than average",
                PerfMetrics.summarize(List.of(sample(0, 30), sample(1, 30),
                        sample(2, 30), sample(3, 2))).medianFps() == 30.0);

        // Gap 4: Dino preset at gate resolution <=960x540.
        check("GAP4 Dino preset width <= 960", Preset.DINO_STORM.width() <= 960);
        check("GAP4 Dino preset height <= 540", Preset.DINO_STORM.height() <= 540);
        SmartSetup.SetupPlan dino = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "dino-storm", "Dino Storm", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 9, 0));
        check("GAP4 Dino-class DX9 plan on A74 within 1280x720 cap",
                dino.profile().width() <= 1280 && dino.profile().height() <= 720);

        // Gap 5: 32-bit engine modelled; OldJava32 uses it; JSON round-trips.
        check("GAP5 BOX86_WOW64 is 32-bit engine", Engine.BOX86_WOW64.is32Bit());
        check("GAP5 BOX64/FEX are not 32-bit", !Engine.BOX64.is32Bit() && !Engine.FEX.is32Bit());
        check("GAP5 OldJava32 preset uses BOX86_WOW64",
                Preset.OLD_JAVA_32.engine() == Engine.BOX86_WOW64);
        CompatProfile javaProfile = CompatProfile.fromPreset("java", "Java", Preset.OLD_JAVA_32);
        check("GAP5 BOX86_WOW64 survives JSON round-trip",
                CompatProfile.fromJson(javaProfile.toJson()).engine() == Engine.BOX86_WOW64);
        SmartSetup.SetupPlan javaPlan = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "java-game", "Java Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.OLD_JAVA, 0, 0));
        check("GAP5 SmartSetup old-Java plan carries 32-bit engine",
                javaPlan.profile().engine() == Engine.BOX86_WOW64);

        // Finding 6: LinuxLight weak -> Box64 + NOT VERIFIED warning; strong keeps FEX.
        SmartSetup.SetupPlan linuxWeak = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "linux-game", "Linux Game", Library.Platform.LINUX,
                SmartSetup.GameKind.GAME, 9, 0));
        check("GAP6 Linux weak uses Box64", linuxWeak.profile().engine() == Engine.BOX64);
        check("GAP6 Linux weak warns FEX NOT VERIFIED",
                linuxWeak.warnings().stream().anyMatch(w -> w.contains("NOT VERIFIED")));
        SmartSetup.SetupPlan linuxStrong = SmartSetup.choose(strong, new SmartSetup.GameHints(
                "linux-game", "Linux Game", Library.Platform.LINUX,
                SmartSetup.GameKind.GAME, 9, 0));
        check("GAP6 Linux strong keeps FEX", linuxStrong.profile().engine() == Engine.FEX);

        return new int[]{passed, failed};
    }

    private static PerfMetrics.Sample sample(long t, double fps) {
        return new PerfMetrics.Sample(t, fps, fps > 0 ? 1000.0 / fps : 0,
                -1, -1, 0, Double.NaN, -1, false);
    }
}
