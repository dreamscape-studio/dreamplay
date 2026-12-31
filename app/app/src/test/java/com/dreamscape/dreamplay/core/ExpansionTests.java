package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tests for the complete-version core expansion. Same plain-main style as
 * {@link CoreTests}; returns {passed, failed}. Includes planted cases that
 * MUST be rejected in every area (non-owned library entry, Epic kill-switch,
 * tampered signed profile, executable mod file, never-grantable plugin
 * capability, public/cloud streaming host, tampered sync ciphertext,
 * modern-DXVK component on Adreno 610, tampered supply-chain bundle).
 */
public final class ExpansionTests {
    private static int passed = 0;
    private static int failed = 0;

    @FunctionalInterface
    private interface ThrowingRunnable { void run() throws Exception; }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkEquals(String name, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) System.out.println("     expected=" + expected + " actual=" + actual);
        check(name, ok);
    }

    private static void checkThrows(String name, Class<? extends Throwable> type,
                                    ThrowingRunnable body) {
        try {
            body.run();
            System.out.println("     expected " + type.getSimpleName() + " but nothing was thrown");
            check(name, false);
        } catch (Throwable t) {
            if (!type.isInstance(t)) System.out.println("     wrong exception: " + t);
            check(name, type.isInstance(t));
        }
    }

    public static int[] run() throws Exception {
        libraryTests();
        storePolicyTests();
        signedProfileTests();
        smartSetupTests();
        inputProfileTests();
        perfMetricsTests();
        modsTests();
        wasmPolicyTests();
        streamingTests();
        encryptedSyncTests();
        developerModeTests();
        componentUpdateTests();
        supplyChainTests();
        return new int[]{passed, failed};
    }

    private static String hash(String s) {
        return SupplyChain.sha256Hex(s.getBytes(StandardCharsets.UTF_8));
    }

    // ---- Library ----

    private static Library.Entry entry(String id, String title, Library.Source source,
                                       boolean owned, Library.InstallState state, long sizeMb) {
        Library.Platform platform = source == Library.Source.LOCAL_LINUX
                ? Library.Platform.LINUX : Library.Platform.WINDOWS;
        String storeId = switch (source) {
            case GOG, EPIC, STEAM -> "store-" + id;
            default -> null;
        };
        return new Library.Entry(id, title, source, platform, owned, state,
                sizeMb, 0, 0, storeId, null);
    }

    private static void libraryTests() {
        Library lib = new Library();
        lib.add(entry("dino-local", "Dino Storm", Library.Source.LOCAL_WINDOWS, true,
                Library.InstallState.INSTALLED, 900));
        lib.add(entry("dino-gog", "Dino Storm", Library.Source.GOG, true,
                Library.InstallState.NOT_INSTALLED, 900));
        lib.add(entry("linux-game", "Linux Game", Library.Source.LOCAL_LINUX, true,
                Library.InstallState.INSTALLED, 300));
        lib.add(entry("steam-game", "Steam Game", Library.Source.STEAM, true,
                Library.InstallState.NOT_INSTALLED, 5000));
        checkEquals("Library holds 4 entries", 4, lib.size());
        checkEquals("Library bySource GOG", 1, lib.bySource(Library.Source.GOG).size());
        checkEquals("Library installed count", 2, lib.installed().size());
        checkEquals("Library installed size", 1200L, lib.totalInstalledSizeMb());
        checkEquals("Library search finds both Dino entries", 2, lib.search("dino").size());
        check("Library duplicate titles grouped",
                lib.duplicateTitles().getOrDefault("dino storm", List.of()).size() == 2);
        checkThrows("PLANTED: non-owned library entry rejected", IllegalArgumentException.class,
                () -> lib.add(entry("pirated", "Not Mine", Library.Source.GOG, false,
                        Library.InstallState.NOT_INSTALLED, 10)));
        checkThrows("Duplicate library id rejected", IllegalArgumentException.class,
                () -> lib.add(entry("dino-local", "Again", Library.Source.LOCAL_WINDOWS, true,
                        Library.InstallState.INSTALLED, 1)));
        checkThrows("Store entry without storeId rejected", IllegalArgumentException.class,
                () -> new Library.Entry("x", "X", Library.Source.EPIC, Library.Platform.WINDOWS,
                        true, Library.InstallState.NOT_INSTALLED, 0, 0, 0, null, null));
        checkThrows("Local entry with storeId rejected", IllegalArgumentException.class,
                () -> new Library.Entry("x", "X", Library.Source.LOCAL_WINDOWS,
                        Library.Platform.WINDOWS, true, Library.InstallState.INSTALLED,
                        0, 0, 0, "store-x", null));
        checkThrows("Traversal library id rejected", IllegalArgumentException.class,
                () -> entry("../evil", "Evil", Library.Source.LOCAL_WINDOWS, true,
                        Library.InstallState.INSTALLED, 1));
        lib.update(lib.byId("dino-gog").orElseThrow()
                .withInstallState(Library.InstallState.INSTALLED));
        checkEquals("Library update install state", 3, lib.installed().size());
        check("Library remove works", lib.remove("steam-game") && lib.size() == 3);
    }

    // ---- Store policy ----

    private static void storePolicyTests() {
        StorePolicy policy = new StorePolicy(false);
        check("GOG offline import allowed", policy.evaluate(StorePolicy.Store.GOG,
                StorePolicy.Action.IMPORT_OFFLINE_FILES, false).allowed());
        check("GOG download denied", !policy.evaluate(StorePolicy.Store.GOG,
                StorePolicy.Action.DOWNLOAD_FROM_STORE, false).allowed());
        check("GOG save sync denied", !policy.evaluate(StorePolicy.Store.GOG,
                StorePolicy.Action.SYNC_SAVES_WITH_STORE, false).allowed());
        StorePolicy.Decision epicNoAck = policy.evaluate(StorePolicy.Store.EPIC,
                StorePolicy.Action.IMPORT_OFFLINE_FILES, false);
        check("Epic without acknowledgement denied with warning",
                !epicNoAck.allowed() && epicNoAck.requiresAcknowledgement()
                        && !epicNoAck.warning().isBlank());
        check("Epic with acknowledgement allowed", policy.evaluate(StorePolicy.Store.EPIC,
                StorePolicy.Action.IMPORT_OFFLINE_FILES, true).allowed());
        check("Epic save sync denied even with acknowledgement",
                !policy.evaluate(StorePolicy.Store.EPIC,
                        StorePolicy.Action.SYNC_SAVES_WITH_STORE, true).allowed());
        StorePolicy killed = new StorePolicy(true);
        check("PLANTED: Epic kill-switch denies even with acknowledgement",
                !killed.evaluate(StorePolicy.Store.EPIC,
                        StorePolicy.Action.IMPORT_OFFLINE_FILES, true).allowed());
        check("Steam display allowed", policy.evaluate(StorePolicy.Store.STEAM,
                StorePolicy.Action.DISPLAY_OWNED, false).allowed());
        check("Steam import denied (display only)", !policy.evaluate(StorePolicy.Store.STEAM,
                StorePolicy.Action.IMPORT_OFFLINE_FILES, true).allowed());
        check("Steam download denied", !policy.evaluate(StorePolicy.Store.STEAM,
                StorePolicy.Action.DOWNLOAD_FROM_STORE, true).allowed());
        for (StorePolicy.Store excluded : List.of(StorePolicy.Store.AMAZON,
                StorePolicy.Store.NILE, StorePolicy.Store.STEAM_CLOUD)) {
            check("PLANTED: " + excluded + " excluded even for display",
                    !policy.evaluate(excluded, StorePolicy.Action.DISPLAY_OWNED, true).allowed()
                            && policy.capabilityOf(excluded) == StorePolicy.Capability.EXCLUDED);
        }
        check("Local files always allowed", policy.evaluate(StorePolicy.Store.LOCAL,
                StorePolicy.Action.IMPORT_OFFLINE_FILES, false).allowed());
        boolean anyPassword = false;
        for (StorePolicy.Store s : StorePolicy.Store.values())
            anyPassword |= policy.mayStoreStorePassword(s);
        check("Store passwords never stored, any store", !anyPassword);
    }

    // ---- Signed profiles ----

    private static void signedProfileTests() throws Exception {
        KeyPair publisher = SignedProfile.generateKeyPair();
        KeyPair attacker = SignedProfile.generateKeyPair();
        CompatProfile profile = CompatProfile.fromPreset("dino-storm", "Dino Storm",
                Preset.DINO_STORM);
        SignedProfile.Envelope envelope = SignedProfile.sign(profile, "publisher-1",
                publisher.getPrivate());
        checkEquals("Signed profile verifies and parses", profile,
                SignedProfile.verifyAndParse(envelope,
                        Map.of("publisher-1", publisher.getPublic())));
        checkEquals("Signed envelope JSON roundtrip", envelope,
                SignedProfile.Envelope.fromJson(envelope.toJson()));

        byte[] tampered = envelope.payload();
        tampered[10] ^= 1;
        SignedProfile.Envelope tamperedEnv = new SignedProfile.Envelope(
                "publisher-1", tampered, envelope.signature());
        checkThrows("PLANTED: tampered signed payload rejected",
                SignedProfile.SignatureException.class,
                () -> SignedProfile.verifyAndParse(tamperedEnv, publisher.getPublic()));
        checkThrows("PLANTED: attacker-signed profile rejected under publisher key",
                SignedProfile.SignatureException.class,
                () -> SignedProfile.verifyAndParse(
                        SignedProfile.sign(profile, "publisher-1", attacker.getPrivate()),
                        publisher.getPublic()));
        checkThrows("Unknown signing keyId rejected before parse",
                SignedProfile.SignatureException.class,
                () -> SignedProfile.verifyAndParse(envelope,
                        Map.of("other-key", publisher.getPublic())));

        // Verify-before-parse: malformed JSON + bad signature must fail as a
        // signature error, proving the parser never saw the payload.
        SignedProfile.Envelope garbage = new SignedProfile.Envelope("publisher-1",
                "{not json at all".getBytes(StandardCharsets.UTF_8), envelope.signature());
        checkThrows("PLANTED: unverified payload never parsed (signature error, not JSON)",
                SignedProfile.SignatureException.class,
                () -> SignedProfile.verifyAndParse(garbage, publisher.getPublic()));

        // Valid signature does not widen the schema: command field still refused.
        String evilJson = "{\"schemaVersion\":1,\"id\":\"evil\",\"gameName\":\"Evil\","
                + "\"engine\":\"BOX64\",\"graphicsPath\":\"WINE_D3D\",\"directX\":9,"
                + "\"width\":800,\"height\":600,\"command\":\"rm -rf /data\"}";
        SignedProfile.Envelope signedEvil = SignedProfile.signPayload(
                evilJson.getBytes(StandardCharsets.UTF_8), "publisher-1",
                publisher.getPrivate());
        checkThrows("PLANTED: validly signed command profile still rejected (declarative only)",
                IllegalArgumentException.class,
                () -> SignedProfile.verifyAndParse(signedEvil, publisher.getPublic()));

        KeyPair ec = KeyPairGenerator.getInstance("EC").generateKeyPair();
        checkThrows("Non-Ed25519 key rejected", SignedProfile.SignatureException.class,
                () -> SignedProfile.verifyAndParse(envelope, ec.getPublic()));
    }

    // ---- Smart setup + fallback chain ----

    private static void smartSetupTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        DeviceProfile strong = DeviceProfile.fromProbes("Adreno 730", "1.3", 12288, 36, 90, false);

        SmartSetup.SetupPlan dx11Weak = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "dx11-game", "DX11 Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 11, 0));
        check("Smart setup DX11 on A74 playable Sarek 720p30", dx11Weak.playable()
                && dx11Weak.profile().graphicsPath() == GraphicsPath.DXVK_SAREK
                && dx11Weak.profile().width() == 1280 && dx11Weak.profile().fpsCap() == 30
                && !dx11Weak.reasons().isEmpty());
        SmartSetup.SetupPlan dx11Strong = SmartSetup.choose(strong, new SmartSetup.GameHints(
                "dx11-game", "DX11 Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 11, 0));
        check("Smart setup DX11 on strong is modern DXVK 1080p60", dx11Strong.playable()
                && dx11Strong.profile().graphicsPath() == GraphicsPath.DXVK_MODERN
                && dx11Strong.profile().width() == 1920 && dx11Strong.profile().fpsCap() == 60);
        SmartSetup.SetupPlan dx12Weak = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "dx12-game", "DX12 Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 12, 0));
        check("PLANTED: smart setup DX12 on A74 unplayable, no fake profile",
                !dx12Weak.playable() && dx12Weak.profile() == null
                        && dx12Weak.reasons().get(0).contains("DirectX 12"));
        SmartSetup.SetupPlan dx12Strong = SmartSetup.choose(strong, new SmartSetup.GameHints(
                "dx12-game", "DX12 Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 12, 0));
        check("Smart setup DX12 on strong is VKD3D", dx12Strong.playable()
                && dx12Strong.profile().graphicsPath() == GraphicsPath.VKD3D);
        SmartSetup.SetupPlan linux = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "linux-game", "Linux Game", Library.Platform.LINUX,
                SmartSetup.GameKind.GAME, 9, 0));
        checkEquals("Smart setup Linux on weak A74 uses Box64 (FEX NOT VERIFIED weak)", Engine.BOX64, linux.profile().engine());
        check("Smart setup Linux weak warns FEX NOT VERIFIED", linux.warnings().stream().anyMatch(w -> w.contains("NOT VERIFIED")));
        SmartSetup.SetupPlan java = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "java-game", "Java Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.OLD_JAVA, 0, 0));
        checkEquals("Smart setup old Java preset", Preset.OLD_JAVA_32, java.preset());
        SmartSetup.SetupPlan tooMuchRam = SmartSetup.choose(a74, new SmartSetup.GameHints(
                "big-game", "Big Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 11, 99999));
        check("Smart setup RAM-too-big unplayable", !tooMuchRam.playable());
        DeviceProfile hot = DeviceProfile.fromProbes("Adreno 610", "1.1", 6144, 48, 10, false);
        SmartSetup.SetupPlan hotPlan = SmartSetup.choose(hot, new SmartSetup.GameHints(
                "dx9-game", "DX9 Game", Library.Platform.WINDOWS,
                SmartSetup.GameKind.GAME, 9, 0));
        check("Smart setup warns on heat and battery", hotPlan.warnings().size() == 2);

        CompatProfile modern = new CompatProfile("modern-game", "Modern Game", null,
                Engine.BOX64, GraphicsPath.DXVK_MODERN, 11, 1920, 1080, 60, 0, "");
        List<SmartSetup.FallbackStep> vulkanChain = SmartSetup.fallbackChain(modern,
                Diagnostics.diagnosePrimary("DXVK: Failed to create Vulkan instance"), a74);
        check("Fallback chain for Vulkan failure is non-empty", !vulkanChain.isEmpty());
        check("Fallback chain never offers modern DXVK on A74",
                vulkanChain.stream().noneMatch(
                        s -> s.profile().graphicsPath() == GraphicsPath.DXVK_MODERN));
        boolean allValid = true;
        for (SmartSetup.FallbackStep s : vulkanChain) {
            try { s.profile().validateForDevice(a74); }
            catch (IllegalArgumentException e) { allValid = false; }
        }
        check("Every fallback step valid on A74", allValid);
        checkEquals("Fallback first step is WineD3D", GraphicsPath.WINE_D3D,
                vulkanChain.get(0).profile().graphicsPath());

        CompatProfile big = new CompatProfile("big-game", "Big Game", null,
                Engine.BOX64, GraphicsPath.DXVK_SAREK, 11, 1920, 1080, 60, 0, "");
        List<SmartSetup.FallbackStep> memChain = SmartSetup.fallbackChain(big,
                Diagnostics.diagnosePrimary("std::bad_alloc"), a74);
        check("Memory fallback lowers resolution one step first",
                !memChain.isEmpty() && memChain.get(0).profile().width() == 1280
                        && memChain.get(0).profile().fpsCap() == 30);
        List<SmartSetup.FallbackStep> jniChain = SmartSetup.fallbackChain(big,
                Diagnostics.diagnosePrimary("java.lang.UnsatisfiedLinkError"), a74);
        check("JNI fallback offers Old Java preset",
                jniChain.size() == 1 && jniChain.get(0).profile().preset() == Preset.OLD_JAVA_32);
        check("Missing-DLL fallback chain empty (no profile fix)",
                SmartSetup.fallbackChain(big, Diagnostics.diagnosePrimary(
                        "import_dll Library d3dx9_43.dll not found"), a74).isEmpty());
    }

    // ---- Input profiles ----

    private static void inputProfileTests() {
        InputProfile p = InputProfile.defaults("default", "Default");
        checkEquals("Input defaults: A is jump", InputProfile.GameAction.JUMP,
                p.gamepad().get(InputProfile.GamepadButton.A));
        InputProfile remapped = p.remapGamepad(InputProfile.GamepadButton.A,
                InputProfile.GameAction.ATTACK);
        check("Gamepad remap swaps instead of losing a binding",
                remapped.gamepad().get(InputProfile.GamepadButton.A)
                        == InputProfile.GameAction.ATTACK
                        && remapped.gamepad().get(InputProfile.GamepadButton.X)
                        == InputProfile.GameAction.JUMP);
        InputProfile kb = p.remapKeyboard("SPACE", InputProfile.GameAction.INTERACT);
        check("Keyboard remap swaps instead of losing a binding",
                kb.keyboard().get("SPACE") == InputProfile.GameAction.INTERACT
                        && kb.keyboard().get("E") == InputProfile.GameAction.JUMP);
        check("Unbound actions reported", p.unboundActions()
                .contains(InputProfile.GameAction.CROUCH));
        checkThrows("Invalid key name rejected", IllegalArgumentException.class,
                () -> p.remapKeyboard("space bar!", InputProfile.GameAction.JUMP));
        checkThrows("Accessibility deadzone out of range rejected",
                IllegalArgumentException.class,
                () -> new InputProfile.Accessibility(1, 0.85, false, false,
                        InputProfile.OneHanded.OFF, false, 0.5, 0.9, 1, false));
        InputProfile lefty = p.withAccessibility(new InputProfile.Accessibility(
                2.0, 1.0, true, true, InputProfile.OneHanded.LEFT, true, 0, 0.2, 1.5, true));
        InputProfile.TouchControl jump = lefty.effectiveTouchControls().stream()
                .filter(c -> c.id().equals("btn-jump")).findFirst().orElseThrow();
        check("One-handed mirrors touch controls and scales them",
                Math.abs(jump.x() - 0.12) < 0.001 && jump.scale() == 2.0);
        checkThrows("Duplicate touch control id rejected", IllegalArgumentException.class,
                () -> new InputProfile("x", "X", List.of(
                        new InputProfile.TouchControl("btn", InputProfile.TouchKind.BUTTON,
                                InputProfile.GameAction.JUMP, 0.5, 0.5, 1, 0.85),
                        new InputProfile.TouchControl("btn", InputProfile.TouchKind.BUTTON,
                                InputProfile.GameAction.ATTACK, 0.6, 0.5, 1, 0.85)),
                        Map.of(), Map.of(), InputProfile.Accessibility.defaults()));
        checkThrows("Off-screen touch control rejected", IllegalArgumentException.class,
                () -> new InputProfile.TouchControl("btn", InputProfile.TouchKind.BUTTON,
                        InputProfile.GameAction.JUMP, 1.5, 0.5, 1, 0.85));
    }

    // ---- Perf metrics / HUD / degrade ----

    private static PerfMetrics.Sample sample(long t, double fps, double temp,
                                             int battery, boolean charging) {
        return new PerfMetrics.Sample(t, fps, fps > 0 ? 1000.0 / fps : 0,
                50, 60, 2048, temp, battery, charging);
    }

    private static void perfMetricsTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        List<PerfMetrics.Sample> window = List.of(
                sample(0, 30, 38, 80, false),
                sample(1_800_000, 28, 41, 70, false),
                sample(3_600_000, 26, 43, 60, false));
        PerfMetrics.Stats stats = PerfMetrics.summarize(window);
        checkEquals("Stats sample count", 3, stats.sampleCount());
        check("Stats average FPS", Math.abs(stats.averageFps() - 28.0) < 0.01);
        check("Stats battery drain 20%/hour",
                Math.abs(stats.batteryDrainPercentPerHour() - 20.0) < 0.01);
        check("Stats estimated minutes remaining 180",
                Math.abs(stats.estimatedMinutesRemaining() - 180.0) < 0.01);
        checkEquals("Thermal state thresholds", PerfMetrics.ThermalState.HOT,
                PerfMetrics.thermalState(46));
        checkEquals("Thermal unknown is UNKNOWN", PerfMetrics.ThermalState.UNKNOWN,
                PerfMetrics.thermalState(Double.NaN));
        check("Empty stats are honest zeros/NaN",
                PerfMetrics.summarize(List.of()).sampleCount() == 0
                        && Double.isNaN(PerfMetrics.summarize(List.of())
                                .batteryDrainPercentPerHour()));

        List<String> hud = PerfMetrics.hudLines(
                new PerfMetrics.Sample(0, 30, 33.3, -1, -1, 2048, Double.NaN, -1, false),
                PerfMetrics.HudSettings.full());
        check("HUD omits unknown temp/battery lines", hud.size() == 3
                && hud.get(0).startsWith("FPS"));
        checkEquals("HUD minimal is FPS only", 1,
                PerfMetrics.hudLines(sample(0, 30, 38, 80, false),
                        PerfMetrics.HudSettings.minimal()).size());

        CompatProfile current = new CompatProfile("game", "Game", null, Engine.BOX64,
                GraphicsPath.DXVK_SAREK, 11, 1920, 1080, 60, 0, "");
        PerfMetrics.Stats okStats = PerfMetrics.summarize(List.of(sample(0, 58, 36, 80, false)));
        checkEquals("Degrade: critical heat pauses", PerfMetrics.DegradeAction.PAUSE_AND_COOL,
                PerfMetrics.suggestDegrade(sample(0, 20, 49, 80, false), okStats,
                        current, a74).action());
        PerfMetrics.DegradeSuggestion hot = PerfMetrics.suggestDegrade(
                sample(0, 20, 46, 80, false), okStats, current, a74);
        check("Degrade: hot lowers resolution and caps FPS with valid profile",
                hot.action() == PerfMetrics.DegradeAction.LOWER_RESOLUTION_AND_CAP_FPS
                        && hot.suggestedProfile() != null
                        && hot.suggestedProfile().width() == 1280
                        && hot.suggestedProfile().fpsCap() == 30);
        checkEquals("Degrade: low battery degrades hard",
                PerfMetrics.DegradeAction.LOWER_RESOLUTION_AND_CAP_FPS,
                PerfMetrics.suggestDegrade(sample(0, 30, 36, 10, false), okStats,
                        current, a74).action());
        List<PerfMetrics.Sample> slow = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) slow.add(sample(i * 1000L, 20, 36, 80, false));
        checkEquals("Degrade: sustained low FPS lowers resolution",
                PerfMetrics.DegradeAction.LOWER_RESOLUTION,
                PerfMetrics.suggestDegrade(sample(0, 20, 36, 80, false),
                        PerfMetrics.summarize(slow), current, a74).action());
        checkEquals("Degrade: warm caps FPS", PerfMetrics.DegradeAction.CAP_FPS_30,
                PerfMetrics.suggestDegrade(sample(0, 55, 42, 80, false), okStats,
                        current, a74).action());
        CompatProfile capped = new CompatProfile("game", "Game", null, Engine.BOX64,
                GraphicsPath.DXVK_SAREK, 11, 1280, 720, 30, 0, "");
        checkEquals("Degrade: fine means NONE", PerfMetrics.DegradeAction.NONE,
                PerfMetrics.suggestDegrade(sample(0, 30, 36, 80, false), okStats,
                        capped, a74).action());
    }

    // ---- Mods ----

    private static Mods.ModManifest mod(String id, int loadOrder, List<String> deps,
                                        List<String> conflicts, String... paths) {
        List<Mods.ModFile> files = new java.util.ArrayList<>();
        for (String path : paths)
            files.add(new Mods.ModFile(path, 100, hash(id + path)));
        return new Mods.ModManifest(id, "Mod " + id, "1.0", "game", files,
                loadOrder, deps, conflicts);
    }

    private static void modsTests() {
        checkThrows("PLANTED: executable mod file .exe rejected",
                IllegalArgumentException.class,
                () -> new Mods.ModFile("evil.exe", 10, hash("x")));
        checkThrows("PLANTED: executable mod file .dll rejected",
                IllegalArgumentException.class,
                () -> new Mods.ModFile("data/evil.dll", 10, hash("x")));
        checkThrows("PLANTED: script mod file .sh rejected",
                IllegalArgumentException.class,
                () -> new Mods.ModFile("run.sh", 10, hash("x")));
        checkThrows("PLANTED: unknown mod extension rejected (allowlist)",
                IllegalArgumentException.class,
                () -> new Mods.ModFile("data/blob.xyz", 10, hash("x")));
        checkThrows("PLANTED: mod path traversal rejected",
                IllegalArgumentException.class,
                () -> new Mods.ModFile("../outside/data.pak", 10, hash("x")));
        checkThrows("PLANTED: absolute mod path rejected",
                IllegalArgumentException.class,
                () -> new Mods.ModFile("/data/game/data.pak", 10, hash("x")));
        checkThrows("Mod file with bad hash rejected", IllegalArgumentException.class,
                () -> new Mods.ModFile("data.pak", 10, "not-a-hash"));

        Mods.ModManifest base = mod("base", 1, List.of(), List.of(),
                "data/textures.pak", "data/shared.dat");
        Mods.ModManifest patch = mod("patch", 2, List.of("base"), List.of(),
                "data/shared.dat", "data/extra.pak");
        List<Mods.Conflict> conflicts = Mods.detectConflicts(List.of(base, patch));
        check("Same-file mod conflict detected with later loader winning",
                conflicts.size() == 1
                        && conflicts.get(0).kind() == Mods.ConflictKind.SAME_FILE
                        && conflicts.get(0).winnerModId().equals("patch"));
        checkEquals("Load order puts dependency first", List.of(base, patch),
                Mods.loadOrder(List.of(patch, base)));

        Mods.ModManifest needy = mod("needy", 1, List.of("missing-mod"), List.of(), "a.pak");
        check("Missing dependency detected", Mods.detectConflicts(List.of(needy)).stream()
                .anyMatch(c -> c.kind() == Mods.ConflictKind.MISSING_DEPENDENCY));
        checkThrows("Load order refuses missing dependency", IllegalArgumentException.class,
                () -> Mods.loadOrder(List.of(needy)));
        Mods.ModManifest cycleA = mod("cycle-a", 1, List.of("cycle-b"), List.of(), "a.pak");
        Mods.ModManifest cycleB = mod("cycle-b", 1, List.of("cycle-a"), List.of(), "b.pak");
        check("Dependency cycle detected",
                Mods.detectConflicts(List.of(cycleA, cycleB)).stream()
                        .anyMatch(c -> c.kind() == Mods.ConflictKind.DEPENDENCY_CYCLE));
        Mods.ModManifest incompatible = mod("other", 1, List.of(), List.of("base"), "c.pak");
        check("Declared incompatibility detected",
                Mods.detectConflicts(List.of(base, incompatible)).stream()
                        .anyMatch(c -> c.kind() == Mods.ConflictKind.DECLARED_INCOMPATIBLE));

        List<Mods.PlanOp> install = Mods.installPlan(patch, Set.of("data/shared.dat"));
        check("Install plan stages, backs up overwritten, then installs",
                install.stream().filter(o -> o.kind() == Mods.PlanOpKind.STAGE_FILE).count() == 2
                        && install.stream().filter(
                                o -> o.kind() == Mods.PlanOpKind.BACKUP_EXISTING).count() == 1
                        && install.get(install.size() - 1).kind() == Mods.PlanOpKind.INSTALL_FILE);
        List<Mods.PlanOp> rollback = Mods.rollbackPlan(patch, Set.of("data/shared.dat"));
        check("Rollback restores backup and deletes added file",
                rollback.stream().anyMatch(o -> o.kind() == Mods.PlanOpKind.RESTORE_BACKUP
                                && o.relativePath().equals("data/shared.dat"))
                        && rollback.stream().anyMatch(
                                o -> o.kind() == Mods.PlanOpKind.DELETE_ADDED_FILE
                                        && o.relativePath().equals("data/extra.pak")));
        List<Mods.PlanOp> purge = Mods.purgePlan(patch, Set.of("data/shared.dat"));
        check("Purge also removes mod metadata, never game originals",
                purge.get(purge.size() - 1).kind() == Mods.PlanOpKind.DELETE_MOD_METADATA
                        && purge.stream().noneMatch(
                                o -> o.kind() == Mods.PlanOpKind.DELETE_ADDED_FILE
                                        && o.relativePath().equals("data/shared.dat")));
        checkThrows("Rollback with foreign backup path refused",
                IllegalArgumentException.class,
                () -> Mods.rollbackPlan(patch, Set.of("data/not-in-mod.dat")));
    }

    // ---- WASM plugin policy ----

    private static WasmPluginPolicy.PluginManifest plugin(
            Set<WasmPluginPolicy.Capability> requested, List<String> hosts) {
        return new WasmPluginPolicy.PluginManifest("plugin", "Plugin", "1.0",
                requested, hosts, 32, 10_000_000, 1024, 1000);
    }

    private static void wasmPolicyTests() {
        var manifest = plugin(Set.of(WasmPluginPolicy.Capability.READ_GAME_METADATA,
                WasmPluginPolicy.Capability.WRITE_OWN_STORAGE), List.of());
        var noGrants = WasmPluginPolicy.evaluate(manifest, Set.of());
        check("Plugin deny-by-default: nothing granted without user grant",
                noGrants.granted().isEmpty() && noGrants.denied().size() == 2);
        var granted = WasmPluginPolicy.evaluate(manifest,
                Set.of(WasmPluginPolicy.Capability.READ_GAME_METADATA));
        check("Plugin granted only requested+user-granted capability",
                granted.mayUse(WasmPluginPolicy.Capability.READ_GAME_METADATA)
                        && !granted.mayUse(WasmPluginPolicy.Capability.WRITE_OWN_STORAGE));
        var evil = plugin(Set.of(WasmPluginPolicy.Capability.PROCESS_EXEC,
                WasmPluginPolicy.Capability.READ_CREDENTIALS,
                WasmPluginPolicy.Capability.MODIFY_GAME_FILES), List.of());
        var evilDecision = WasmPluginPolicy.evaluate(evil, Set.of(
                WasmPluginPolicy.Capability.PROCESS_EXEC,
                WasmPluginPolicy.Capability.READ_CREDENTIALS,
                WasmPluginPolicy.Capability.MODIFY_GAME_FILES));
        check("PLANTED: never-grantable capabilities denied even if user grants",
                evilDecision.granted().isEmpty() && evilDecision.denied().size() == 3);
        checkThrows("PLANTED: wildcard network host rejected",
                IllegalArgumentException.class,
                () -> plugin(Set.of(WasmPluginPolicy.Capability.NETWORK), List.of("*.example.com")));
        checkThrows("Network capability without host allowlist rejected",
                IllegalArgumentException.class,
                () -> plugin(Set.of(WasmPluginPolicy.Capability.NETWORK), List.of()));
        check("Network with exact host grantable", WasmPluginPolicy.evaluate(
                plugin(Set.of(WasmPluginPolicy.Capability.NETWORK), List.of("api.example.com")),
                Set.of(WasmPluginPolicy.Capability.NETWORK))
                .mayUse(WasmPluginPolicy.Capability.NETWORK));
        checkThrows("Over-cap memory quota rejected, not clamped",
                IllegalArgumentException.class,
                () -> new WasmPluginPolicy.PluginManifest("p", "P", "1",
                        Set.of(), List.of(), 4096, 1000, 0, 100));
        check("Quota violations reported",
                WasmPluginPolicy.quotaViolations(manifest,
                        new WasmPluginPolicy.Usage(64, 10, 10, 10)).size() == 1
                        && WasmPluginPolicy.quotaViolations(manifest,
                                new WasmPluginPolicy.Usage(16, 10, 10, 10)).isEmpty());
    }

    // ---- Streaming ----

    private static StreamingConfig stream(String address, boolean own) {
        return new StreamingConfig("Gaming PC", StreamingConfig.HostKind.OWN_WINDOWS_PC,
                address, 47989, own, StreamingConfig.PairingState.PAIRED,
                1280, 720, 30, 10, StreamingConfig.Codec.H264, false, true);
    }

    private static void streamingTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        check("Private LAN streaming config accepted",
                stream("192.168.1.20", true).warningsFor(a74).isEmpty());
        check("Tailscale-range address accepted", stream("100.100.1.2", true) != null);
        check(".local address accepted", stream("gaming-pc.local", true) != null);
        checkThrows("PLANTED: public IP streaming host rejected",
                IllegalArgumentException.class, () -> stream("8.8.8.8", true));
        checkThrows("PLANTED: cloud streaming host rejected",
                IllegalArgumentException.class,
                () -> stream("myhost.amazonaws.com", true));
        checkThrows("PLANTED: URL streaming address rejected",
                IllegalArgumentException.class,
                () -> stream("https://192.168.1.20/stream", true));
        checkThrows("PLANTED: credentials in streaming address rejected",
                IllegalArgumentException.class,
                () -> stream("user:pass@192.168.1.20", true));
        checkThrows("PLANTED: not-own-device streaming rejected",
                IllegalArgumentException.class, () -> stream("192.168.1.20", false));
        StreamingConfig heavy = new StreamingConfig("PC",
                StreamingConfig.HostKind.OWN_LINUX_PC, "10.0.0.5", 47989, true,
                StreamingConfig.PairingState.UNPAIRED, 1920, 1080, 60, 50,
                StreamingConfig.Codec.AV1, true, true);
        check("Weak-device streaming warnings cover res/fps/bitrate/AV1/HDR/pairing",
                heavy.warningsFor(a74).size() >= 5);
        check("Pairing PIN format", StreamingConfig.isValidPairingPin("1234")
                && !StreamingConfig.isValidPairingPin("12")
                && !StreamingConfig.isValidPairingPin("abcd"));
    }

    // ---- Encrypted sync ----

    private static void encryptedSyncTests() {
        char[] passphrase = "correct horse battery".toCharArray();
        byte[] plaintext = "{\"library\":[\"dino-storm\"]}".getBytes(StandardCharsets.UTF_8);
        EncryptedSync.Envelope env = EncryptedSync.encrypt(plaintext, passphrase, 3,
                "phone-1", EncryptedSync.MIN_ITERATIONS, 1000L, new SecureRandom());
        check("Sync roundtrip decrypts", java.util.Arrays.equals(plaintext,
                EncryptedSync.decrypt(env, passphrase)));
        check("Sync ciphertext is not plaintext",
                !new String(env.ciphertext(), StandardCharsets.UTF_8).contains("dino"));
        checkEquals("Sync envelope JSON roundtrip", env,
                EncryptedSync.Envelope.fromJson(env.toJson()));
        checkThrows("PLANTED: wrong sync passphrase rejected",
                EncryptedSync.DecryptionException.class,
                () -> EncryptedSync.decrypt(env, "wrong passphrase".toCharArray()));
        byte[] tampered = env.ciphertext();
        tampered[0] ^= 1;
        EncryptedSync.Envelope tamperedEnv = new EncryptedSync.Envelope(env.version(),
                env.iterations(), env.salt(), env.iv(), tampered, env.baseRevision(),
                env.deviceId(), env.createdAtEpochMilli());
        checkThrows("PLANTED: tampered sync ciphertext rejected",
                EncryptedSync.DecryptionException.class,
                () -> EncryptedSync.decrypt(tamperedEnv, passphrase));
        EncryptedSync.Envelope metadataTampered = new EncryptedSync.Envelope(env.version(),
                env.iterations(), env.salt(), env.iv(), env.ciphertext(), 99,
                env.deviceId(), env.createdAtEpochMilli());
        checkThrows("PLANTED: tampered sync revision rejected (AAD binding)",
                EncryptedSync.DecryptionException.class,
                () -> EncryptedSync.decrypt(metadataTampered, passphrase));
        checkThrows("Short sync passphrase rejected", IllegalArgumentException.class,
                () -> EncryptedSync.encrypt(plaintext, "short".toCharArray(), 0, "phone-1"));
        checkThrows("Below-minimum PBKDF2 iterations rejected",
                IllegalArgumentException.class,
                () -> new EncryptedSync.Envelope(1, 1000, new byte[16], new byte[12],
                        new byte[32], 0, "phone-1", 0));

        checkEquals("Sync in-sync assessed", EncryptedSync.SyncStatus.IN_SYNC,
                EncryptedSync.assess(new EncryptedSync.SyncState(3, 3, 3)));
        checkEquals("Sync local-ahead assessed", EncryptedSync.SyncStatus.LOCAL_AHEAD,
                EncryptedSync.assess(new EncryptedSync.SyncState(3, 4, 3)));
        checkEquals("Sync remote-ahead assessed", EncryptedSync.SyncStatus.REMOTE_AHEAD,
                EncryptedSync.assess(new EncryptedSync.SyncState(3, 3, 5)));
        EncryptedSync.SyncState conflict = new EncryptedSync.SyncState(3, 4, 5);
        checkEquals("Sync both-changed is CONFLICT, never auto-resolved",
                EncryptedSync.SyncStatus.CONFLICT, EncryptedSync.assess(conflict));
        EncryptedSync.ResolutionPlan keepBoth = EncryptedSync.resolutionPlan(conflict,
                EncryptedSync.ResolutionChoice.KEEP_BOTH_MANUAL_MERGE);
        check("Sync keep-both plan overwrites nothing",
                !keepBoth.uploadLocal() && !keepBoth.downloadRemote()
                        && keepBoth.keepRemoteCopyAside());
        checkThrows("Sync resolution refused when no conflict",
                IllegalArgumentException.class,
                () -> EncryptedSync.resolutionPlan(new EncryptedSync.SyncState(3, 4, 3),
                        EncryptedSync.ResolutionChoice.KEEP_LOCAL));
    }

    // ---- Developer mode ----

    private static void developerModeTests() {
        DeveloperMode.Settings on = DeveloperMode.Settings.on();
        DeveloperMode.SafetyGuards guards = DeveloperMode.guardsFor(on);
        check("Developer mode does not weaken safety guards",
                guards.signedProfilesRequired() && guards.declarativeProfilesOnly()
                        && guards.storePolicyEnforced() && guards.pluginCapabilitiesEnforced());
        check("No telemetry in developer mode either",
                !DeveloperMode.telemetryAllowed(on) && !guards.telemetryEnabled());
        check("Log export needs user initiation + redaction preview",
                DeveloperMode.mayExportLogs(on, true, true)
                        && !DeveloperMode.mayExportLogs(on, false, true)
                        && !DeveloperMode.mayExportLogs(on, true, false));

        String redacted = DeveloperMode.redact(
                "login nero@example.com password=hunter2 Authorization: Bearer abc.def.ghi "
                + "path /home/nero/games/dino ip 192.168.1.20 token: xyz123");
        check("Redaction removes email/password/bearer/path/ip/token",
                !redacted.contains("nero@example.com") && !redacted.contains("hunter2")
                        && !redacted.contains("abc.def.ghi") && !redacted.contains("/home/nero")
                        && !redacted.contains("192.168.1.20") && !redacted.contains("xyz123"));
        DeveloperMode.LogBuffer buffer = new DeveloperMode.LogBuffer(3);
        buffer.add("first password=secret1");
        buffer.add("second");
        buffer.add("third");
        buffer.add("fourth");
        check("Log buffer is bounded and redacts on ingest",
                buffer.size() == 3 && !buffer.exportText().contains("secret1")
                        && buffer.lines().get(0).equals("second"));
    }

    // ---- Component updates ----

    private static ComponentUpdates.ComponentVersion component(
            ComponentUpdates.Component c, String version, Set<GpuVendor> vendors) {
        return new ComponentUpdates.ComponentVersion(c, version, vendors, 0, 0,
                hash(c + version), 1000);
    }

    private static void componentUpdateTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        DeviceProfile mali = DeviceProfile.fromProbes("Mali-G52", "1.1", 4096, 36, 80, false);
        check("Version comparison", ComponentUpdates.compareVersions("2.10", "2.9") > 0
                && ComponentUpdates.compareVersions("1.0", "1.0.0") == 0
                && ComponentUpdates.compareVersions("1.0-rc1", "1.0") == 0);

        var state = new ComponentUpdates.InstalledState();
        state.installInitial(component(ComponentUpdates.Component.DXVK_SAREK, "1.0", Set.of()));
        state.installInitial(component(ComponentUpdates.Component.WINE, "9.0", Set.of()));
        var plan = ComponentUpdates.planUpdate(state,
                List.of(component(ComponentUpdates.Component.DXVK_SAREK, "1.1", Set.of())), a74);
        ComponentUpdates.applyUpdate(state, plan);
        checkEquals("Component update applied", "1.1",
                state.current(ComponentUpdates.Component.DXVK_SAREK).version());
        checkEquals("Previous component version kept", "1.0",
                state.previous(ComponentUpdates.Component.DXVK_SAREK).version());
        ComponentUpdates.rollback(state, ComponentUpdates.Component.DXVK_SAREK);
        checkEquals("Component rollback restores previous", "1.0",
                state.current(ComponentUpdates.Component.DXVK_SAREK).version());
        ComponentUpdates.rollback(state, ComponentUpdates.Component.DXVK_SAREK);
        checkEquals("Component rollback is itself reversible", "1.1",
                state.current(ComponentUpdates.Component.DXVK_SAREK).version());
        checkThrows("Rollback with no previous version throws", IllegalStateException.class,
                () -> ComponentUpdates.rollback(state, ComponentUpdates.Component.WINE));

        checkThrows("PLANTED: modern DXVK component refused on Adreno 610",
                IllegalArgumentException.class,
                () -> ComponentUpdates.planUpdate(state,
                        List.of(component(ComponentUpdates.Component.DXVK_MODERN, "2.0",
                                Set.of())), a74));
        checkThrows("PLANTED: VKD3D component refused on Adreno 610",
                IllegalArgumentException.class,
                () -> ComponentUpdates.planUpdate(state,
                        List.of(component(ComponentUpdates.Component.VKD3D, "2.0",
                                Set.of())), a74));
        check("Sarek component refused on Mali",
                component(ComponentUpdates.Component.DXVK_SAREK, "1.1", Set.of())
                        .rejectionFor(mali) != null);
        check("Legacy component refused on Adreno",
                component(ComponentUpdates.Component.DXVK_LEGACY, "1.1", Set.of())
                        .rejectionFor(a74) != null);
        check("Vendor-restricted component refused on other vendor",
                component(ComponentUpdates.Component.GPU_DRIVER_LAYER, "1.0",
                        Set.of(GpuVendor.MALI)).rejectionFor(a74) != null);
        check("Minimum-Vulkan component refused on old Vulkan",
                new ComponentUpdates.ComponentVersion(ComponentUpdates.Component.WINE,
                        "9.1", Set.of(), 1, 3, hash("wine91"), 1000)
                        .rejectionFor(a74) != null);
        checkThrows("Downgrade as update refused", IllegalArgumentException.class,
                () -> ComponentUpdates.planUpdate(state,
                        List.of(component(ComponentUpdates.Component.WINE, "8.0",
                                Set.of())), a74));
        checkThrows("Same-version update refused", IllegalArgumentException.class,
                () -> ComponentUpdates.planUpdate(state,
                        List.of(component(ComponentUpdates.Component.WINE, "9.0",
                                Set.of())), a74));
        checkThrows("Bundle with one bad component refused whole (all-or-nothing)",
                IllegalArgumentException.class,
                () -> ComponentUpdates.planUpdate(state, List.of(
                        component(ComponentUpdates.Component.WINE, "9.1", Set.of()),
                        component(ComponentUpdates.Component.DXVK_MODERN, "2.0", Set.of())),
                        a74));
        checkEquals("State unchanged after refused bundle", "9.0",
                state.current(ComponentUpdates.Component.WINE).version());
        checkThrows("Component without verified manifest digest rejected",
                IllegalArgumentException.class,
                () -> new ComponentUpdates.ComponentVersion(
                        ComponentUpdates.Component.WINE, "9.1", Set.of(), 0, 0,
                        "unverified", 1000));
    }

    // ---- Supply chain ----

    private static void supplyChainTests() {
        byte[] a = "alpha".getBytes(StandardCharsets.UTF_8);
        byte[] b = "beta!".getBytes(StandardCharsets.UTF_8);
        SupplyChain.Manifest manifest = new SupplyChain.Manifest("dxvk-sarek", "1.1", List.of(
                new SupplyChain.Entry("lib/dxvk.so", SupplyChain.sha256Hex(a), a.length),
                new SupplyChain.Entry("share/config.txt", SupplyChain.sha256Hex(b), b.length)));
        Map<String, byte[]> good = Map.of("lib/dxvk.so", a, "share/config.txt", b);
        check("Supply-chain verification passes on exact bundle",
                SupplyChain.verify(manifest, good).ok());
        SupplyChain.requireVerified(manifest, good);
        check("Supply-chain requireVerified passes silently on good bundle", true);

        byte[] tampered = a.clone();
        tampered[0] ^= 1;
        var tamperedResult = SupplyChain.verify(manifest,
                Map.of("lib/dxvk.so", tampered, "share/config.txt", b));
        check("PLANTED: tampered bundle file detected",
                !tamperedResult.ok() && tamperedResult.problems().stream().anyMatch(
                        p -> p.kind() == SupplyChain.ProblemKind.HASH_MISMATCH));
        checkThrows("PLANTED: requireVerified refuses tampered bundle",
                SecurityException.class,
                () -> SupplyChain.requireVerified(manifest,
                        Map.of("lib/dxvk.so", tampered, "share/config.txt", b)));
        check("Missing bundle file detected",
                SupplyChain.verify(manifest, Map.of("lib/dxvk.so", a)).problems().stream()
                        .anyMatch(p -> p.kind() == SupplyChain.ProblemKind.MISSING));
        check("Extra unlisted bundle file detected",
                SupplyChain.verify(manifest, Map.of("lib/dxvk.so", a,
                        "share/config.txt", b, "evil.sh",
                        "x".getBytes(StandardCharsets.UTF_8))).problems().stream()
                        .anyMatch(p -> p.kind() == SupplyChain.ProblemKind.EXTRA));
        check("Size mismatch detected",
                SupplyChain.verify(manifest, Map.of("lib/dxvk.so",
                        "alpha-longer".getBytes(StandardCharsets.UTF_8),
                        "share/config.txt", b)).problems().stream()
                        .anyMatch(p -> p.kind() == SupplyChain.ProblemKind.SIZE_MISMATCH));

        SupplyChain.Manifest reordered = new SupplyChain.Manifest("dxvk-sarek", "1.1", List.of(
                new SupplyChain.Entry("share/config.txt", SupplyChain.sha256Hex(b), b.length),
                new SupplyChain.Entry("lib/dxvk.so", SupplyChain.sha256Hex(a), a.length)));
        checkEquals("Canonical manifest digest is order-independent",
                manifest.canonicalDigest(), reordered.canonicalDigest());
        checkThrows("Manifest traversal path rejected", IllegalArgumentException.class,
                () -> new SupplyChain.Entry("../evil", hash("x"), 1));
        checkThrows("Manifest duplicate path rejected", IllegalArgumentException.class,
                () -> new SupplyChain.Manifest("m", "1", List.of(
                        new SupplyChain.Entry("a.txt", hash("a"), 1),
                        new SupplyChain.Entry("a.txt", hash("a"), 1))));
        checkEquals("SHA-256 of empty input is the known digest",
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                SupplyChain.sha256Hex(new byte[0]));
    }
}
