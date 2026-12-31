package com.dreamscape.dreamplay.mods;

import com.dreamscape.dreamplay.core.Mods;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * X1 regression tests for lane-fuzz T09/T10/M07/M08/T08 (+M06/M09, T11).
 * Plain-main, counted checks; exit 1 on any failure.
 * Traversal/injection must be rejected with IllegalArgumentException
 * (planted layer.meta: IllegalStateException), and planted victims outside
 * layers/ must survive untouched.
 */
public final class ModsFixTests {
    private static int passed, failed;
    private static final String H = "0".repeat(64);
    private static final byte[] ABC = "abc".getBytes(StandardCharsets.UTF_8);

    @FunctionalInterface
    private interface Throwing { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        traversalTests();
        injectionTests();
        plantedMetaTests();
        positiveControlTests();
        System.out.printf("ModsFixTests: %d passed, %d failed%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    // ---- T09/T10: modId traversal ---------------------------------------

    private static void traversalTests() throws Exception {
        Path root = Files.createTempDirectory("lane-x1-trav-");
        Path game = root.resolve("game"), state = root.resolve("state");
        Files.createDirectories(game);
        ModLayerStore store = new ModLayerStore(game, state);

        // Victims outside layers/, exactly as fuzz T09/T10 planted them.
        Path victim = state.resolve("victim");
        Files.createDirectories(victim);
        Files.write(victim.resolve("keep.txt"), ("keep").getBytes(StandardCharsets.UTF_8));
        Path outside = state.resolve("outside");
        Files.createDirectories(outside);
        Files.write(outside.resolve("layer.meta"), ("id=outside\nname=" + b64("Out") + "\nversion=1\ngame=game1\n"
                + "loadOrder=0\nfile=" + b64("a.txt") + " 3 " + H + "\n").getBytes(StandardCharsets.UTF_8));

        expectIAE("T09 purge('../victim') rejected", () -> store.purge("../victim"));
        check("T09 victim outside layers/ intact",
                new String(Files.readAllBytes(victim.resolve("keep.txt")), StandardCharsets.UTF_8).equals("keep"));
        expectIAE("T10 manifest('../outside') rejected",
                () -> store.manifest("../outside"));
        expectIAE("enable('../outside') rejected", () -> store.enable("../outside"));
        expectIAE("disable('../victim') rejected", () -> store.disable("../victim"));
        expectIAE("verifyLayer('../outside') rejected",
                () -> store.verifyLayer("../outside"));
        check("victim+outside still intact after all traversal attempts",
                Files.exists(victim.resolve("keep.txt"))
                && Files.exists(outside.resolve("layer.meta")));

        for (String bad : new String[]{"..\\victim", "a/b", "a\\b", "/abs",
                "..", ".", "", "UPPER", ".tmp-x", "a..b", "a.", "-lead",
                "a b", "a\nb", "a".repeat(65)})
            expectIAE("purge rejects id '" + printable(bad) + "'",
                    () -> store.purge(bad));
        expectIAE("purge(null) rejected", () -> store.purge(null));
        expectIAE("manifest(null) rejected", () -> store.manifest(null));

        // Planted active.txt cannot smuggle a traversal id into enabled().
        Files.write(state.resolve("active.txt"), ("../outside\n").getBytes(StandardCharsets.UTF_8));
        expectThrows("enabled() rejects planted traversal id in active.txt",
                store::enabled);
        Files.delete(state.resolve("active.txt"));
        check("victim intact after planted active.txt",
                Files.exists(victim.resolve("keep.txt")));

        // installed() never surfaces invalid layer dir names.
        Files.createDirectories(state.resolve("layers/Bad Dir"));
        Files.createDirectories(state.resolve("layers/.tmp-junk"));
        check("installed() excludes invalid/tmp dir names",
                store.installed().isEmpty());
    }

    // ---- M07/M08/T08 (+M06/M09): layer.meta newline injection -----------

    private static void injectionTests() throws Exception {
        Path root = Files.createTempDirectory("lane-x1-inj-");
        Path game = root.resolve("game"), state = root.resolve("state");
        Files.createDirectories(game);
        ModLayerStore store = new ModLayerStore(game, state);
        Path src = root.resolve("src");
        Files.createDirectories(src);
        Files.write(src.resolve("a.txt"), ABC);
        Path zip = root.resolve("m.zip");
        writeZip(zip);

        String evilDep = "x\nfile=" + b64("evil.txt") + " 3 " + H;
        expectIAE("T08/M07 installZip dep newline injection rejected",
                () -> store.installZip(manifest("m1", "1", List.of(evilDep),
                        List.of()), zip));
        expectIAE("M07 install dep newline injection rejected",
                () -> store.install(manifest("m1", "1", List.of(evilDep),
                        List.of()), src));
        expectIAE("M08 installZip version newline injection rejected",
                () -> store.installZip(manifest("m1", "1\nfile=x", List.of(),
                        List.of()), zip));
        expectIAE("M08 install version newline injection rejected",
                () -> store.install(manifest("m1", "1\nfile=x", List.of(),
                        List.of()), src));
        check("injection attempts staged nothing", store.installed().isEmpty()
                && !Files.exists(state.resolve("layers/m1")));

        for (String badVersion : new String[]{"1\rfile=x", "1 0", "1=2",
                "1\u0001", " 1", "1 ", "1/2", "1\\2"})
            expectIAE("version rejected: '" + printable(badVersion) + "'",
                    () -> store.install(manifest("m1", badVersion, List.of(),
                            List.of()), src));
        for (String badDep : new String[]{"../evil", "..\\evil", "a/b",
                "a b", "", "UPPER", "x\rfile=y"})
            expectIAE("M06 dep rejected: '" + printable(badDep) + "'",
                    () -> store.install(manifest("m1", "1", List.of(badDep),
                            List.of()), src));
        for (String badConflict : new String[]{"../../x", "x\nfile=y", "a/b"})
            expectIAE("M09 conflict rejected: '" + printable(badConflict) + "'",
                    () -> store.install(manifest("m1", "1", List.of(),
                            List.of(badConflict)), src));
        check("still nothing staged after all injection variants",
                store.installed().isEmpty());
    }

    // ---- planted layer.meta on disk gets no trust on read ---------------

    private static void plantedMetaTests() throws Exception {
        Path root = Files.createTempDirectory("lane-x1-meta-");
        Path game = root.resolve("game"), state = root.resolve("state");
        Files.createDirectories(game);
        ModLayerStore store = new ModLayerStore(game, state);
        String base = "id=planted\nname=" + b64("P") + "\nversion=1\n"
                + "game=game1\nloadOrder=0\nfile=" + b64("a.txt")
                + " 3 " + H + "\n";

        plant(state, "planted", base + "dep=../evil\n");
        expectThrows("planted meta dep traversal rejected on read",
                () -> store.manifest("planted"));
        plant(state, "planted", base.replace("version=1", "version=1 0"));
        expectThrows("planted meta bad version rejected on read",
                () -> store.manifest("planted"));
        plant(state, "planted", base + "evil=1\n");
        expectThrows("planted meta unknown key rejected on read",
                () -> store.manifest("planted"));
        plant(state, "planted", base + "version=2\n");
        expectThrows("planted meta duplicate singleton rejected on read",
                () -> store.manifest("planted"));
        plant(state, "planted", base.replace("id=planted", "id=other"));
        expectThrows("planted meta id mismatch rejected on read",
                () -> store.manifest("planted"));
        plant(state, "planted", "garbage\nfile=onlyonepart\n");
        expectThrows("T11 malformed meta clean rejection (no NPE/AIOOBE)",
                () -> store.manifest("planted"));
        plant(state, "planted", base);
        check("well-formed planted meta still readable",
                store.manifest("planted").files().size() == 1);
    }

    // ---- positive controls: legitimate mods unaffected ------------------

    private static void positiveControlTests() throws Exception {
        Path root = Files.createTempDirectory("lane-x1-ok-");
        Path game = root.resolve("game"), state = root.resolve("state");
        Files.createDirectories(game);
        Files.write(game.resolve("a.txt"), ("vanilla").getBytes(StandardCharsets.UTF_8));
        ModLayerStore store = new ModLayerStore(game, state);
        Path src = root.resolve("src");
        Files.createDirectories(src);
        Files.write(src.resolve("a.txt"), ABC);

        store.install(manifest("base-mod", "1.0", List.of(), List.of()), src);
        // Name is b64 in layer.meta: newline in name is safe and round-trips.
        Mods.ModManifest top = new Mods.ModManifest("top.mod_2",
                "Evil\nfile=" + b64("evil.txt") + " 3 " + H,
                "1.0-beta+2", "game1", List.of(modFile()), 10,
                List.of("base-mod"), List.of("some-conflict"));
        Path zip = root.resolve("top.zip");
        writeZip(zip);
        store.installZip(top, zip);

        Mods.ModManifest read = store.manifest("top.mod_2");
        check("legit manifest round-trips (files/deps/conflict/version)",
                read.files().size() == 1
                && read.dependencies().equals(List.of("base-mod"))
                && read.conflictsWith().equals(List.of("some-conflict"))
                && read.version().equals("1.0-beta+2")
                && read.name().equals(top.name()));
        store.enable("base-mod");
        store.enable("top.mod_2");
        check("legit enable + resolve wins",
                store.enabled().equals(List.of("base-mod", "top.mod_2"))
                && new String(Files.readAllBytes(store.resolve("a.txt").file()), StandardCharsets.UTF_8).equals("abc"));
        store.verifyLayer("top.mod_2");
        check("legit verifyLayer passes", true);
        store.purge("top.mod_2");
        store.purge("base-mod");
        check("legit purge removes layers, vanilla intact",
                store.installed().isEmpty()
                && new String(Files.readAllBytes(game.resolve("a.txt")), StandardCharsets.UTF_8).equals("vanilla"));
    }

    // ---- helpers ----------------------------------------------------------

    private static Mods.ModFile modFile() throws Exception {
        return new Mods.ModFile("a.txt", ABC.length, HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(ABC)));
    }

    private static Mods.ModManifest manifest(String id, String version,
            List<String> deps, List<String> conflicts) throws Exception {
        return new Mods.ModManifest(id, id, version, "game1",
                List.of(modFile()), 0, deps, conflicts);
    }

    private static void plant(Path state, String id, String meta)
            throws IOException {
        Path layer = state.resolve("layers").resolve(id);
        Files.createDirectories(layer);
        Files.write(layer.resolve("layer.meta"), (meta).getBytes(StandardCharsets.UTF_8));
    }

    private static void writeZip(Path zip) throws IOException {
        try (var out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("a.txt"));
            out.write(ABC);
            out.closeEntry();
        }
    }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String printable(String s) {
        return s.replace("\n", "\\n").replace("\r", "\\r")
                .replace("\u0001", "\\u0001");
    }

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void expectIAE(String name, Throwing body) {
        try {
            body.run();
            check(name + " [no exception]", false);
        } catch (IllegalArgumentException e) {
            check(name, true);
        } catch (Exception e) {
            check(name + " [wrong exception: " + e + "]", false);
        }
    }

    private static void expectThrows(String name, Throwing body) {
        try {
            body.run();
            check(name + " [no exception]", false);
        } catch (IllegalArgumentException | IllegalStateException e) {
            check(name, true);
        } catch (Exception e) {
            check(name + " [wrong exception: " + e + "]", false);
        }
    }
}
