package com.dreamscape.dreamplay.core;

import java.util.List;
import java.util.Map;
import java.util.Set;
import com.dreamscape.dreamplay.core.ContainerCloneExport.*;

/** Self-contained checks incl. PLANTED violations that must be refused. */
public final class ContainerCloneExportTest {
    static int checks = 0, failures = 0;
    static void check(String name, boolean cond) {
        checks++;
        if (!cond) { failures++; System.out.println("FAIL " + name); }
        else System.out.println("PASS " + name);
    }
    static final String H = "a".repeat(64);
    static Entry f(String p, long s) { return new Entry(p, s, H, Kind.FILE); }

    public static void main(String[] args) {
        Container src = new Container("game-one", "Game One", false, List.of(
            f("game/save.dat", 1_000_000), f("game/data.bin", 2_000_000),
            new Entry("game", 0, null, Kind.DIR)));
        Set<String> ids = Set.of("game-one", "other");
        Set<String> names = Set.of("Game One", "Other");
        long plenty = 10L * 1024 * 1024 * 1024;

        // --- clone: good + planted refusals ---
        ClonePlan good = ContainerCloneExport.planClone(
            src, "game-two", "Game Two", plenty, ids, names, false);
        check("clone-good-ok", good.ok());
        check("clone-estimate>=content", good.estimatedBytes() >= 3_000_000);
        check("clone-required>estimate-margin", good.requiredFreeBytes() > good.estimatedBytes());
        check("clone-cleanup-never-source",
            good.partialCleanup() != null
            && good.partialCleanup().neverDeleteId().equals("game-one")
            && good.partialCleanup().deletePaths().stream()
                 .noneMatch(p -> p.contains("game-one")));
        check("PLANTED clone-while-running-refused", !ContainerCloneExport.planClone(
            new Container("game-one", "Game One", true, src.entries()),
            "game-two", "Game Two", plenty, ids, names, false).ok());
        check("PLANTED clone-overwrite-id-refused", !ContainerCloneExport.planClone(
            src, "other", "Fresh", plenty, ids, names, false).ok());
        check("PLANTED clone-overwrite-name-refused", !ContainerCloneExport.planClone(
            src, "fresh-id", "other", plenty, ids, names, false).ok());
        check("PLANTED clone-target-path-exists-refused", !ContainerCloneExport.planClone(
            src, "fresh-id", "Fresh", plenty, ids, names, true).ok());
        check("PLANTED clone-same-id-refused", !ContainerCloneExport.planClone(
            src, "game-one", "Fresh", plenty, ids, names, false).ok());
        check("PLANTED clone-bad-id-refused", !ContainerCloneExport.planClone(
            src, "../evil", "Fresh", plenty, ids, names, false).ok());
        check("PLANTED clone-bad-name-refused", !ContainerCloneExport.planClone(
            src, "fresh-id", "a/b", plenty, ids, names, false).ok());
        check("PLANTED clone-insufficient-space-refused", !ContainerCloneExport.planClone(
            src, "game-two", "Game Two", 3_000_000, ids, names, false).ok());
        check("PLANTED cleanup-source-alias-refused",
            ContainerCloneExport.partialCleanupPlan("game-one", "game-one") == null);
        check("PLANTED cleanup-list-touching-source-unsafe",
            !ContainerCloneExport.cleanupListSafe("game-one", "game-two",
                List.of("containers/game-one/save.dat")));
        check("PLANTED cleanup-list-traversal-unsafe",
            !ContainerCloneExport.cleanupListSafe("game-one", "game-two",
                List.of("containers/game-two/../game-one/x")));
        check("cleanup-list-target-only-safe",
            ContainerCloneExport.cleanupListSafe("game-one", "game-two",
                List.of("containers/game-two/partial.tmp")));

        // --- export: secrets always excluded, caps refuse whole ---
        Container withSecrets = new Container("game-one", "Game One", false, List.of(
            f("game/save.dat", 100), f("game/settings.ini", 50),
            f(".ssh/id_rsa", 10), f("config/credentials.json", 10),
            f("game/.env", 10), f("keys/server.pem", 10),
            f("auth/token.txt", 10), f("game/my-secret-notes.txt", 10),
            new Entry("game/link", 0, null, Kind.SYMLINK),
            new Entry("game/nohash.bin", 10, null, Kind.FILE),
            new Entry("game/device", 0, null, Kind.OTHER)));
        ExportManifest m = ContainerCloneExport.planExport(withSecrets);
        check("export-ok", m.ok());
        check("export-includes-only-benign", m.included().size() == 2);
        check("export-excludes-9", m.excluded().size() == 9);
        check("PLANTED export-no-secret-in-included-or-hashes",
            m.included().stream().noneMatch(e -> ContainerCloneExport.isSecretPath(e.path()))
            && m.hashList().keySet().stream().noneMatch(ContainerCloneExport::isSecretPath));
        check("export-hash-list-size", m.hashList().size() == 2);
        check("export-total", m.totalBytes() == 150);
        check("secret-variants-caught",
            ContainerCloneExport.isSecretPath("a/.ENV")
            && ContainerCloneExport.isSecretPath("a/id_ed25519")
            && ContainerCloneExport.isSecretPath("a/passwords.txt")
            && ContainerCloneExport.isSecretPath("a/api_key.txt"));
        check("benign-not-secret",
            !ContainerCloneExport.isSecretPath("game/save.dat")
            && !ContainerCloneExport.isSecretPath("game/readme.txt"));
        Container huge = new Container("game-one", "Game One", false,
            List.of(f("game/big.bin", ContainerCloneExport.MAX_EXPORT_FILE_BYTES + 1)));
        ExportManifest hm = ContainerCloneExport.planExport(huge);
        check("PLANTED export-over-cap-refused-not-truncated",
            !hm.ok() && hm.included().isEmpty());

        // --- import: planted attacks refused ---
        ExportManifest goodM = ContainerCloneExport.planExport(src);
        check("import-good-ok", ContainerCloneExport.validateImport(
            goodM, Set.of("other"), plenty).ok());
        check("PLANTED import-unknown-version-refused", !ContainerCloneExport.validateImport(
            new ExportManifest(99, "game-two", "Game Two", goodM.included(),
                List.of(), goodM.totalBytes(), goodM.hashList(), List.of()),
            Set.of(), plenty).ok());
        check("PLANTED import-traversal-refused", !ContainerCloneExport.validateImport(
            manifestWith(new Entry("../escape.txt", 1, H, Kind.FILE)), Set.of(), plenty).ok());
        check("PLANTED import-absolute-refused", !ContainerCloneExport.validateImport(
            manifestWith(new Entry("/etc/passwd", 1, H, Kind.FILE)), Set.of(), plenty).ok());
        check("PLANTED import-drive-absolute-refused", !ContainerCloneExport.validateImport(
            manifestWith(new Entry("C:/windows/x", 1, H, Kind.FILE)), Set.of(), plenty).ok());
        check("PLANTED import-backslash-refused", !ContainerCloneExport.validateImport(
            manifestWith(new Entry("game\\..\\x", 1, H, Kind.FILE)), Set.of(), plenty).ok());
        check("PLANTED import-symlink-refused", !ContainerCloneExport.validateImport(
            manifestWith(new Entry("game/link", 0, null, Kind.SYMLINK)), Set.of(), plenty).ok());
        check("PLANTED import-secret-entry-refused", !ContainerCloneExport.validateImport(
            manifestWith(f(".ssh/id_rsa", 1)), Set.of(), plenty).ok());
        check("PLANTED import-duplicate-refused", !ContainerCloneExport.validateImport(
            new ExportManifest(1, "game-two", "Game Two",
                List.of(f("a.txt", 1), f("a.txt", 1)), List.of(), 2,
                Map.of("a.txt", H), List.of()), Set.of(), plenty).ok());
        check("PLANTED import-hash-mismatch-refused", !ContainerCloneExport.validateImport(
            new ExportManifest(1, "game-two", "Game Two",
                List.of(f("a.txt", 1)), List.of(), 1,
                Map.of("a.txt", "b".repeat(64)), List.of()), Set.of(), plenty).ok());
        check("PLANTED import-overwrite-refused", !ContainerCloneExport.validateImport(
            goodM, Set.of("game-one"), plenty).ok());
        check("PLANTED import-insufficient-space-refused", !ContainerCloneExport.validateImport(
            goodM, Set.of(), 1000).ok());

        // --- Simple vs Pro ---
        String simple = ContainerCloneExport.view(Mode.SIMPLE, "Clone", src, "Game Two", m);
        check("simple-plain-confirm", simple.contains("Clone") && simple.contains("MB"));
        check("PLANTED simple-leaks-no-paths-hashes-secrets",
            !simple.contains("save.dat") && !simple.contains(H)
            && !simple.contains("id_rsa") && !simple.contains("EXCLUDE"));
        String pro = ContainerCloneExport.view(Mode.PRO, "Export", src, "Game Two", m);
        check("pro-detailed-manifest",
            pro.contains("INCLUDE game/save.dat") && pro.contains("EXCLUDE")
            && pro.contains(H) && pro.contains("capBytes="));

        System.out.println("CHECKS " + (checks - failures) + "/" + checks
            + " failures=" + failures);
        if (failures > 0) System.exit(1);
    }

    static ExportManifest manifestWith(Entry e) {
        Map<String, String> hashes = e.kind() == Kind.FILE
            ? Map.of(e.path(), H) : Map.of();
        return new ExportManifest(1, "game-two", "Game Two", List.of(e),
            List.of(), e.sizeBytes(), hashes, List.of());
    }
}
