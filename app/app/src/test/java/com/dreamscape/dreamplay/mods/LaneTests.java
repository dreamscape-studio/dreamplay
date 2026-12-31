package com.dreamscape.dreamplay.mods;

import com.dreamscape.dreamplay.core.Mods;
import com.dreamscape.dreamplay.core.WasmPluginPolicy;
import com.dreamscape.dreamplay.core.WasmPluginPolicy.Capability;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Plain-main tests, core style. Planted escape cases must be refused. */
public final class LaneTests {
    private static int passed, failed;

    public static void main(String[] args) throws Exception {
        Path fixtureDir = Path.of(args.length > 0 ? args[0] : "build/fixtures");
        Files.createDirectories(fixtureDir);
        Files.write(fixtureDir.resolve("valid.wasm"), WasmFixtures.valid());
        Files.write(fixtureDir.resolve("escape-wasi.wasm"), WasmFixtures.escapeWasi());
        Files.write(fixtureDir.resolve("escape-exec.wasm"), WasmFixtures.escapeExec());
        Files.write(fixtureDir.resolve("loop.wasm"), WasmFixtures.loop());
        Files.write(fixtureDir.resolve("grow.wasm"), WasmFixtures.grow());

        modTests();
        zipTests();
        wasmAdmissionTests();
        hostGateTests();

        System.out.printf("LaneTests: %d passed, %d failed%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    // ---- mods ------------------------------------------------------------

    private static void modTests() throws Exception {
        Path root = Files.createTempDirectory("lane-mods-");
        Path game = root.resolve("game"), state = root.resolve("state");
        write(game.resolve("data/texture.png"), "VANILLA-TEX");
        write(game.resolve("data/level.map"), "VANILLA-MAP");
        String vanillaHash = treeHash(game);
        ModLayerStore store = new ModLayerStore(game, state);
        Path view = root.resolve("view");

        // Install + enable: overlay wins, vanilla untouched.
        Path srcA = root.resolve("srcA");
        write(srcA.resolve("data/texture.png"), "MOD-A-TEX");
        write(srcA.resolve("data/extra.txt"), "A-EXTRA");
        Mods.ModManifest a = manifest("mod-a", 10, List.of(), List.of(),
                Map.of("data/texture.png", "MOD-A-TEX", "data/extra.txt", "A-EXTRA"));
        store.install(a, srcA);
        check("resolve before enable is vanilla",
                store.resolve("data/texture.png").source() == ModLayerStore.Source.VANILLA);
        store.enable("mod-a");
        var r = store.resolve("data/texture.png");
        check("enabled mod wins resolution", r.source() == ModLayerStore.Source.MOD
                && r.modId().equals("mod-a")
                && new String(Files.readAllBytes(r.file()), StandardCharsets.UTF_8).equals("MOD-A-TEX"));
        check("mod-added file resolves", store.resolve("data/extra.txt") != null);
        check("vanilla-only file still resolves",
                store.resolve("data/level.map").source() == ModLayerStore.Source.VANILLA);
        check("unknown file resolves null", store.resolve("data/nope.txt") == null);
        store.materializeUpper(view);
        check("view has winning file + manifest",
                new String(Files.readAllBytes(view.resolve("data/texture.png")), StandardCharsets.UTF_8).equals("MOD-A-TEX")
                && new String(Files.readAllBytes(view.resolve("VIEW-MANIFEST.txt")), StandardCharsets.UTF_8)
                        .contains("data/texture.png <- mod-a"));
        check("game folder byte-identical after install/enable/view",
                treeHash(game).equals(vanillaHash));

        // Stacked mod, same file, higher load order wins; disable reverts.
        Path srcB = root.resolve("srcB");
        write(srcB.resolve("DATA/Texture.PNG"), "MOD-B-TEX");
        store.install(manifest("mod-b", 20, List.of(), List.of(),
                Map.of("DATA/Texture.PNG", "MOD-B-TEX")), srcB);
        store.enable("mod-b");
        check("later load order wins, case-insensitive shadow",
                new String(Files.readAllBytes(store.resolve("data/texture.png").file()), StandardCharsets.UTF_8)
                        .equals("MOD-B-TEX"));
        store.disable("mod-b");
        check("disable reverts to lower mod",
                new String(Files.readAllBytes(store.resolve("data/texture.png").file()), StandardCharsets.UTF_8)
                        .equals("MOD-A-TEX"));

        // Declared incompatibility + dependency rules.
        Path srcC = root.resolve("srcC");
        write(srcC.resolve("c.txt"), "C");
        store.install(manifest("mod-c", 5, List.of(), List.of("mod-a"),
                Map.of("c.txt", "C")), srcC);
        expectThrows("declared-incompatible enable refused",
                () -> store.enable("mod-c"));
        Path srcD = root.resolve("srcD");
        write(srcD.resolve("d.txt"), "D");
        store.install(manifest("mod-d", 30, List.of("mod-b"), List.of(),
                Map.of("d.txt", "D")), srcD);
        expectThrows("missing-dependency enable refused",
                () -> store.enable("mod-d"));
        store.enable("mod-b");
        store.enable("mod-d");
        expectThrows("disable of needed dependency refused",
                () -> store.disable("mod-b"));

        // Persistence across reopen.
        ModLayerStore reopened = new ModLayerStore(game, state);
        check("enabled set persists in load order",
                reopened.enabled().equals(List.of("mod-a", "mod-b", "mod-d")));

        // Transactional view: injected failure leaves previous view intact.
        store.materializeUpper(view);
        String viewBefore = new String(Files.readAllBytes(view.resolve("data/texture.png")), StandardCharsets.UTF_8);
        store.materializeFailureHook = () -> { throw new RuntimeException("boom"); };
        expectThrows("materialize failure surfaces", () -> store.materializeUpper(view));
        store.materializeFailureHook = null;
        check("previous view intact after failed materialize",
                new String(Files.readAllBytes(view.resolve("data/texture.png")), StandardCharsets.UTF_8).equals(viewBefore));
        expectThrows("view inside game dir refused",
                () -> store.materializeUpper(game.resolve("view")));

        // Purge everything: exact vanilla returns.
        for (String id : List.of("mod-d", "mod-b", "mod-a", "mod-c")) store.purge(id);
        store.materializeUpper(view);
        check("purge restores vanilla resolution",
                new String(Files.readAllBytes(store.resolve("data/texture.png").file()), StandardCharsets.UTF_8)
                        .equals("VANILLA-TEX"));
        check("view empty after purge",
                new String(Files.readAllBytes(view.resolve("VIEW-MANIFEST.txt")), StandardCharsets.UTF_8).isEmpty());
        check("game folder byte-identical after purge",
                treeHash(game).equals(vanillaHash));
        check("no layers remain", store.installed().isEmpty());

        // Planted escapes / tampering.
        Path srcBad = root.resolve("srcBad");
        write(srcBad.resolve("x.txt"), "REAL");
        expectThrows("hash mismatch install refused", () -> store.install(
                manifest("mod-bad", 1, List.of(), List.of(), Map.of("x.txt", "FAKE")),
                srcBad));
        check("failed install stages nothing", store.installed().isEmpty());

        Path outside = root.resolve("outside.txt");
        write(outside, "SECRET");
        Path srcLink = root.resolve("srcLink");
        Files.createDirectories(srcLink);
        Files.createSymbolicLink(srcLink.resolve("x.txt"), outside);
        expectThrows("symlink source file refused", () -> store.install(
                manifest("mod-link", 1, List.of(), List.of(),
                        Map.of("x.txt", "SECRET")), srcLink));

        Path srcE = root.resolve("srcE");
        write(srcE.resolve("e.txt"), "E");
        store.install(manifest("mod-e", 1, List.of(), List.of(),
                Map.of("e.txt", "E")), srcE);
        write(state.resolve("layers/mod-e/e.txt"), "TAMPERED");
        expectThrows("tampered layer refused at enable", () -> store.enable("mod-e"));
        Files.delete(state.resolve("layers/mod-e/e.txt"));
        Files.createSymbolicLink(state.resolve("layers/mod-e/e.txt"), outside);
        expectThrows("symlink-swapped layer refused", () -> store.verifyLayer("mod-e"));
        check("outside file never touched",
                new String(Files.readAllBytes(outside), StandardCharsets.UTF_8).equals("SECRET"));
        store.purge("mod-e");
    }

    private static void zipTests() throws Exception {
        Path root = Files.createTempDirectory("lane-zip-");
        Path game = root.resolve("game"), state = root.resolve("state");
        write(game.resolve("keep.txt"), "KEEP");
        ModLayerStore store = new ModLayerStore(game, state);
        Mods.ModManifest m = manifest("zip-mod", 1, List.of(), List.of(),
                Map.of("data/z.txt", "ZED"));

        Path good = root.resolve("good.zip");
        zip(good, Map.of("data/z.txt", "ZED"));
        store.installZip(m, good);
        store.enable("zip-mod");
        check("zip mod installs and resolves",
                new String(Files.readAllBytes(store.resolve("data/z.txt").file()), StandardCharsets.UTF_8).equals("ZED"));
        store.purge("zip-mod");

        Path slip = root.resolve("slip.zip");
        zip(slip, Map.of("../evil.txt", "EVIL", "data/z.txt", "ZED"));
        expectThrows("zip-slip entry refused", () -> store.installZip(m, slip));
        check("zip-slip wrote nothing outside",
                !Files.exists(root.resolve("evil.txt"))
                && !Files.exists(state.resolve("evil.txt")));

        Path exe = root.resolve("exe.zip");
        zip(exe, Map.of("data/z.txt", "ZED", "payload.dll", "MZ"));
        expectThrows("executable in package refused", () -> store.installZip(m, exe));

        Path extra = root.resolve("extra.zip");
        zip(extra, Map.of("data/z.txt", "ZED", "sneaky.txt", "S"));
        expectThrows("unmanifested extra file refused",
                () -> store.installZip(m, extra));

        Path dup = root.resolve("dup.zip");
        zip(dup, new LinkedHashMap<>(Map.of(
                "data/z.txt", "ZED", "DATA/Z.TXT", "ZED2")));
        expectThrows("case-insensitive duplicate entry refused",
                () -> store.installZip(m, dup));

        Path missing = root.resolve("missing.zip");
        zip(missing, Map.of("other.txt", "O"));
        expectThrows("package missing manifest file refused",
                () -> store.installZip(m, missing));

        // Zip bomb shape: entry inflates far beyond its manifest size.
        Path bomb = root.resolve("bomb.zip");
        zip(bomb, Map.of("data/z.txt", "Z".repeat(1_000_000)));
        expectThrows("entry larger than manifest refused while inflating",
                () -> store.installZip(m, bomb));
        check("no zip escape left a layer", store.installed().isEmpty());
    }

    // ---- wasm admission ----------------------------------------------------

    private static WasmPluginPolicy.PluginManifest plugin(
            Set<Capability> requested, List<String> hosts,
            int memMb, long fuel, int storageKb, int runtimeMs) {
        return new WasmPluginPolicy.PluginManifest("plug-1", "Plug", "1.0",
                requested, hosts, memMb, fuel, storageKb, runtimeMs);
    }

    private static void wasmAdmissionTests() {
        var manifest = plugin(Set.of(Capability.SHOW_NOTIFICATION),
                List.of(), 16, 100_000, 64, 1_000);
        var admission = PluginSandbox.admit(WasmFixtures.valid(), manifest,
                Set.of(Capability.SHOW_NOTIFICATION));
        check("valid module admitted with granted import",
                admission.decision().mayUse(Capability.SHOW_NOTIFICATION)
                && admission.memoryMaxPages() == 2);

        expectThrows("WASI import escape refused", () -> PluginSandbox.admit(
                WasmFixtures.escapeWasi(), manifest,
                Set.of(Capability.SHOW_NOTIFICATION)));
        expectThrows("env.exec import escape refused", () -> PluginSandbox.admit(
                WasmFixtures.escapeExec(), manifest,
                Set.of(Capability.SHOW_NOTIFICATION)));
        expectThrows("ungranted network import refused", () -> PluginSandbox.admit(
                WasmFixtures.ungrantedNet(), manifest,
                Set.of(Capability.SHOW_NOTIFICATION)));
        expectThrows("memory without maximum refused", () -> PluginSandbox.admit(
                WasmFixtures.noMaxMemory(), manifest, Set.of()));
        expectThrows("memory over quota refused", () -> PluginSandbox.admit(
                WasmFixtures.overQuotaMemory(), manifest, Set.of()));
        expectThrows("shared memory refused", () -> PluginSandbox.admit(
                WasmFixtures.sharedMemory(), manifest, Set.of()));
        expectThrows("start section refused", () -> PluginSandbox.admit(
                WasmFixtures.startSection(), manifest, Set.of()));
        expectThrows("imported memory refused", () -> PluginSandbox.admit(
                WasmFixtures.importedMemory(), manifest, Set.of()));
        expectThrows("missing run export refused", () -> PluginSandbox.admit(
                WasmFixtures.noRunExport(), manifest, Set.of()));
        expectThrows("duplicate section refused", () -> PluginSandbox.admit(
                WasmFixtures.duplicateSection(), manifest,
                Set.of(Capability.SHOW_NOTIFICATION)));
        byte[] truncated = Arrays.copyOf(WasmFixtures.valid(), 20);
        expectThrows("truncated module refused", () -> PluginSandbox.admit(
                truncated, manifest, Set.of(Capability.SHOW_NOTIFICATION)));
        byte[] badMagic = WasmFixtures.valid().clone();
        badMagic[1] = 0x62;
        expectThrows("bad magic refused", () -> PluginSandbox.admit(
                badMagic, manifest, Set.of(Capability.SHOW_NOTIFICATION)));
        expectThrows("oversized module refused", () -> PluginSandbox.admit(
                new byte[WasmModuleInspector.MAX_MODULE_BYTES + 1],
                manifest, Set.of()));
        // Never-grantable capability in manifest cannot widen admission.
        var greedy = plugin(Set.of(Capability.PROCESS_EXEC,
                Capability.SHOW_NOTIFICATION), List.of(), 16, 100_000, 64, 1_000);
        var greedyAdmission = PluginSandbox.admit(WasmFixtures.valid(), greedy,
                Set.of(Capability.PROCESS_EXEC, Capability.SHOW_NOTIFICATION));
        check("never-grantable capability stays denied even if user grants",
                !greedyAdmission.decision().mayUse(Capability.PROCESS_EXEC));
    }

    // ---- host gate ---------------------------------------------------------

    private static void hostGateTests() throws Exception {
        Path root = Files.createTempDirectory("lane-gate-");
        var manifest = plugin(Set.of(Capability.READ_GAME_METADATA,
                        Capability.WRITE_OWN_STORAGE, Capability.SHOW_NOTIFICATION,
                        Capability.NETWORK),
                List.of("api.example.com"), 16, 100_000, 4, 1_000);
        var decision = WasmPluginPolicy.evaluate(manifest, Set.of(
                Capability.READ_GAME_METADATA, Capability.WRITE_OWN_STORAGE,
                Capability.SHOW_NOTIFICATION, Capability.NETWORK));
        List<String> fetched = new ArrayList<>();
        HostGate gate = new HostGate(manifest, decision, root.resolve("storage"),
                Map.of("title", "Game", "version", "1.2"),
                Map.of("slot_count", "3"),
                (host, path) -> { fetched.add(host + path);
                        return HostGate.utf8("OK"); });
        gate.beginCall();
        check("granted metadata read", gate.readGameMetadata("title").equals("Game"));
        gate.storageWrite("notes/a.txt", HostGate.utf8("hello"));
        check("own storage roundtrip",
                new String(gate.storageRead("notes/a.txt"), StandardCharsets.UTF_8)
                        .equals("hello"));
        gate.notify("hi");
        check("notification recorded", gate.notifications().equals(List.of("hi")));
        check("allowlisted fetch passes gate",
                new String(gate.netFetch("api.example.com", "/v1/x"),
                        StandardCharsets.UTF_8).equals("OK")
                && fetched.equals(List.of("api.example.com/v1/x")));

        // Escapes: each is a strike; use fresh gates to isolate.
        expectViolation("metadata key escape (credentials) refused",
                freshGate(root, manifest, decision), g -> g.readGameMetadata("credentials"));
        expectViolation("save metadata without capability refused",
                freshGate(root, manifest, decision), g -> g.readSaveMetadata("slot_count"));
        expectViolation("storage traversal refused",
                freshGate(root, manifest, decision),
                g -> g.storageWrite("../other-plugin/x.txt", HostGate.utf8("x")));
        expectViolation("storage absolute path refused",
                freshGate(root, manifest, decision),
                g -> g.storageWrite("/etc/passwd", HostGate.utf8("x")));
        expectViolation("network evil host refused",
                freshGate(root, manifest, decision),
                g -> g.netFetch("evil.example.com", "/"));
        expectViolation("network subdomain of allowlisted refused",
                freshGate(root, manifest, decision),
                g -> g.netFetch("sub.api.example.com", "/"));
        expectViolation("network userinfo smuggling refused",
                freshGate(root, manifest, decision),
                g -> g.netFetch("api.example.com@evil.example.com", "/"));
        expectViolation("network path traversal refused",
                freshGate(root, manifest, decision),
                g -> g.netFetch("api.example.com", "/../secret"));
        expectViolation("oversized notification refused",
                freshGate(root, manifest, decision),
                g -> g.notify("x".repeat(201)));

        // Storage quota (4KB) and symlink inside storage.
        HostGate quota = freshGate(root, manifest, decision);
        quota.beginCall();
        expectThrows("storage quota enforced",
                () -> quota.storageWrite("big.bin", new byte[5 * 1024]));
        Path plugDir = root.resolve("storage/plug-1");
        Files.createDirectories(plugDir);
        Path link = plugDir.resolve("link");
        if (!Files.exists(link))
            Files.createSymbolicLink(link, root.resolve("outside"));
        Files.createDirectories(root.resolve("outside"));
        HostGate sym = freshGate(root, manifest, decision);
        sym.beginCall();
        expectThrows("storage symlink escape refused",
                () -> sym.storageWrite("link/evil.txt", HostGate.utf8("x")));
        check("symlink target untouched",
                !Files.exists(root.resolve("outside/evil.txt")));

        // Fuel: 1500 fuel affords one storage write (1000), not two.
        var lowFuel = plugin(Set.of(Capability.WRITE_OWN_STORAGE),
                List.of(), 16, 1_500, 64, 1_000);
        HostGate fuel = new HostGate(lowFuel,
                WasmPluginPolicy.evaluate(lowFuel,
                        Set.of(Capability.WRITE_OWN_STORAGE)),
                root.resolve("storage2"), Map.of(), Map.of(), null);
        fuel.beginCall();
        fuel.storageWrite("a.txt", HostGate.utf8("1"));
        expectThrows("fuel quota enforced mid-call",
                () -> fuel.storageWrite("b.txt", HostGate.utf8("2")));

        // Wall clock: fake clock jumps past deadline.
        AtomicLong now = new AtomicLong(0);
        HostGate timed = new HostGate(manifest, decision,
                root.resolve("storage3"), Map.of(), Map.of(), null, now::get);
        timed.beginCall();
        now.set(10_000);
        expectThrows("runtime quota enforced",
                () -> timed.readGameMetadata("title"));

        // Strikes disable; revoke is immediate.
        HostGate strikes = freshGate(root, manifest, decision);
        strikes.beginCall();
        for (int i = 0; i < 3; i++) {
            try { strikes.netFetch("evil.example.com", "/"); }
            catch (HostGate.Violation expected) { /* strike */ }
        }
        check("plugin disabled after 3 strikes", strikes.isDisabled());
        expectThrows("disabled plugin calls refused",
                () -> strikes.readGameMetadata("title"));
        HostGate revoked = freshGate(root, manifest, decision);
        revoked.beginCall();
        revoked.revoke();
        expectThrows("revoked plugin calls refused immediately",
                () -> revoked.readGameMetadata("title"));
    }

    private static HostGate freshGate(Path root,
            WasmPluginPolicy.PluginManifest m,
            WasmPluginPolicy.Decision d) throws IOException {
        HostGate g = new HostGate(m, d, root.resolve("storage"),
                Map.of("title", "Game"), Map.of(),
                (host, path) -> HostGate.utf8("OK"));
        g.beginCall();
        return g;
    }

    // ---- helpers -----------------------------------------------------------

    private interface Throwing { void run() throws Exception; }
    private interface GateAction { void run(HostGate g) throws Exception; }

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
    private static void expectThrows(String name, Throwing t) {
        try {
            t.run();
            failed++; System.out.println("FAIL " + name + " (nothing thrown)");
        } catch (Exception e) {
            passed++; System.out.println("PASS " + name + " [" + e.getMessage() + "]");
        }
    }
    private static void expectViolation(String name, HostGate g, GateAction a) {
        expectThrows(name, () -> a.run(g));
    }

    private static Mods.ModManifest manifest(String id, int loadOrder,
            List<String> deps, List<String> conflicts, Map<String, String> files)
            throws Exception {
        List<Mods.ModFile> mf = new ArrayList<>();
        for (var e : files.entrySet()) {
            byte[] b = e.getValue().getBytes(StandardCharsets.UTF_8);
            mf.add(new Mods.ModFile(e.getKey(), b.length,
                    HexFormat.of().formatHex(
                            MessageDigest.getInstance("SHA-256").digest(b))));
        }
        return new Mods.ModManifest(id, id, "1.0", "test-game", mf,
                loadOrder, deps, conflicts);
    }

    private static void write(Path p, String content) throws IOException {
        Files.createDirectories(p.getParent());
        Files.write(p, (content).getBytes(StandardCharsets.UTF_8));
    }

    private static void zip(Path file, Map<String, String> entries) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
    }

    private static String treeHash(Path root) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.sorted().toList()) {
                md.update(root.relativize(p).toString()
                        .getBytes(StandardCharsets.UTF_8));
                if (Files.isRegularFile(p)) md.update(Files.readAllBytes(p));
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }
}
