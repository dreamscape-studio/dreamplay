package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * DreamPlay AAAA109 staging model: container clone/export/import safety.
 * Pure plans/decisions only. No Android APIs, no filesystem mutation,
 * no network. Executors must re-check every refusal at apply time
 * (TOCTOU: running state, existence and free space can change).
 */
public final class ContainerCloneExport {
    private ContainerCloneExport() {}

    public static final int MANIFEST_VERSION = 1;
    public static final long MARGIN_FLOOR_BYTES = 64L * 1024 * 1024;
    public static final long OVERHEAD_FLOOR_BYTES = 16L * 1024 * 1024;
    public static final long MAX_EXPORT_TOTAL_BYTES = 64L * 1024 * 1024 * 1024;
    public static final long MAX_EXPORT_FILE_BYTES = 16L * 1024 * 1024 * 1024;
    public static final int MAX_ENTRIES = 200_000;

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{2,63}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:.*");

    public enum Mode { SIMPLE, PRO }
    public enum Kind { FILE, DIR, SYMLINK, OTHER }

    public record Entry(String path, long sizeBytes, String sha256, Kind kind) {}
    public record Container(String id, String name, boolean running,
                            List<Entry> entries) {}
    public record Excluded(String path, String reason) {}

    public record CleanupPlan(String targetId, List<String> deletePaths,
                              String neverDeleteId, List<String> steps) {}

    public record ClonePlan(boolean ok, List<String> refusals,
                            long estimatedBytes, long requiredFreeBytes,
                            CleanupPlan partialCleanup) {}

    public record ExportManifest(int version, String containerId, String name,
                                 List<Entry> included, List<Excluded> excluded,
                                 long totalBytes, Map<String, String> hashList,
                                 List<String> refusals) {
        public boolean ok() { return refusals.isEmpty(); }
    }

    public record ImportResult(boolean ok, List<String> refusals,
                               long totalBytes, int entryCount) {}

    // ---------- shared validation ----------

    public static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    public static boolean validName(String name) {
        if (name == null) return false;
        String t = name.trim();
        if (t.isEmpty() || t.length() > 64 || !t.equals(name)) return false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '/' || c == '\\') return false;
        }
        return true;
    }

    /** Relative, normalised, in-container path only. Fail-closed. */
    public static String pathRefusal(String path) {
        if (path == null || path.isEmpty()) return "empty-path";
        if (path.indexOf('\0') >= 0) return "nul-in-path";
        if (path.startsWith("/") || path.startsWith("\\")) return "absolute-path";
        if (DRIVE.matcher(path).matches()) return "absolute-path-drive";
        if (path.indexOf('\\') >= 0) return "backslash-path";
        if (path.length() > 1024) return "path-too-long";
        for (String seg : path.split("/", -1)) {
            if (seg.isEmpty()) return "empty-segment";
            if (seg.equals(".")) return "dot-segment";
            if (seg.equals("..")) return "path-traversal";
        }
        return null;
    }

    /**
     * Credential/secret detection, fail-closed: any token or substring hit
     * excludes. False positives cost a file; false negatives leak secrets.
     */
    public static boolean isSecretPath(String path) {
        if (path == null) return true;
        String p = path.toLowerCase(Locale.ROOT);
        String[] substrings = {
            "credential", "secret", "password", "passwd", "private_key",
            "privatekey", "id_rsa", "id_ed25519", "id_ecdsa", "keystore",
            ".env", ".ssh", ".gnupg", "api_key", "apikey", "access_token",
            "refresh_token", "auth_token", "session_cookie", "cookie",
            ".pem", ".key", ".p12", ".pfx", "wallet", "seed_phrase",
            "mnemonic", "bearer"
        };
        for (String s : substrings) if (p.contains(s)) return true;
        Set<String> tokens = Set.of("token", "auth", "session", "ssh",
            "gnupg", "credentials", "secrets", "keys", "key", "cert",
            "certificate", "login", "account", "accounts");
        for (String seg : p.split("/")) {
            for (String tok : seg.split("[^a-z0-9]+")) {
                if (tokens.contains(tok)) return true;
            }
        }
        return false;
    }

    private static long sumSizes(List<Entry> entries, List<String> refusals) {
        long total = 0;
        for (Entry e : entries) {
            if (e == null) { refusals.add("null-entry"); continue; }
            if (e.sizeBytes() < 0) { refusals.add("negative-size:" + e.path()); continue; }
            try { total = Math.addExact(total, e.sizeBytes()); }
            catch (ArithmeticException ex) { refusals.add("size-overflow"); return -1; }
        }
        return total;
    }

    // ---------- clone ----------

    public static ClonePlan planClone(Container source, String newId,
            String newName, long freeBytes, Set<String> existingIds,
            Set<String> existingNames, boolean targetPathExists) {
        List<String> r = new ArrayList<>();
        if (source == null) {
            return new ClonePlan(false, List.of("null-source"), 0, 0, null);
        }
        if (!validId(source.id())) r.add("invalid-source-id");
        if (source.running()) r.add("source-running");
        if (!validId(newId)) r.add("invalid-new-id");
        else {
            if (newId.equals(source.id())) r.add("new-id-equals-source");
            if (existingIds != null) {
                for (String id : existingIds)
                    if (id != null && id.equalsIgnoreCase(newId))
                        r.add("id-already-exists-never-overwrite");
            }
        }
        if (!validName(newName)) r.add("invalid-new-name");
        else if (existingNames != null) {
            for (String n : existingNames)
                if (n != null && n.equalsIgnoreCase(newName))
                    r.add("name-already-exists-never-overwrite");
        }
        if (targetPathExists) r.add("target-path-exists-never-overwrite");
        if (freeBytes < 0) r.add("negative-free-space");
        if (source.entries() == null) r.add("null-entries");
        else if (source.entries().size() > MAX_ENTRIES) r.add("too-many-entries");

        long content = 0, estimated = 0, required = 0;
        if (source.entries() != null) {
            content = sumSizes(source.entries(), r);
            if (content >= 0) {
                try {
                    long overhead = Math.max(OVERHEAD_FLOOR_BYTES, content / 20);
                    estimated = Math.addExact(content, overhead);
                    long margin = Math.max(MARGIN_FLOOR_BYTES, estimated / 10);
                    required = Math.addExact(estimated, margin);
                } catch (ArithmeticException ex) { r.add("size-overflow"); }
                if (freeBytes >= 0 && required > 0 && freeBytes < required)
                    r.add("insufficient-free-space-with-margin");
            }
        }
        CleanupPlan cleanup = r.isEmpty()
            ? partialCleanupPlan(source.id(), newId) : null;
        if (cleanup == null && r.isEmpty()) r.add("cleanup-plan-refused");
        return new ClonePlan(r.isEmpty(), List.copyOf(r), estimated, required,
                             r.isEmpty() ? cleanup : null);
    }

    /**
     * Partial-clone cleanup: deletes only under the clone target, never
     * the source. Returns null (refuse) if target could alias source.
     */
    public static CleanupPlan partialCleanupPlan(String sourceId, String targetId) {
        if (!validId(sourceId) || !validId(targetId)) return null;
        if (sourceId.equalsIgnoreCase(targetId)) return null;
        String prefix = "containers/" + targetId + "/";
        List<String> steps = List.of(
            "verify-target-id-equals:" + targetId,
            "verify-target-id-not-source:" + sourceId,
            "verify-partial-clone-marker-present",
            "delete-only-under:" + prefix,
            "never-delete:containers/" + sourceId + "/",
            "remove-target-registry-entry-last");
        return new CleanupPlan(targetId, List.of(prefix), sourceId, steps);
    }

    /** Guard an executor-supplied cleanup list before any deletion. */
    public static boolean cleanupListSafe(String sourceId, String targetId,
                                          List<String> deletePaths) {
        if (partialCleanupPlan(sourceId, targetId) == null) return false;
        if (deletePaths == null || deletePaths.isEmpty()) return false;
        String prefix = "containers/" + targetId + "/";
        String sourcePrefix = "containers/" + sourceId + "/";
        for (String p : deletePaths) {
            if (p == null || !p.startsWith(prefix)) return false;
            if (p.startsWith(sourcePrefix)) return false;
            if (p.contains("..") || p.startsWith("/") || p.indexOf('\\') >= 0)
                return false;
        }
        return true;
    }

    // ---------- export ----------

    public static ExportManifest planExport(Container source) {
        List<String> r = new ArrayList<>();
        List<Entry> included = new ArrayList<>();
        List<Excluded> excluded = new ArrayList<>();
        Map<String, String> hashes = new LinkedHashMap<>();
        if (source == null || !validId(source.id()) || source.entries() == null) {
            return new ExportManifest(MANIFEST_VERSION,
                source == null ? "" : String.valueOf(source.id()), "",
                List.of(), List.of(), 0, Map.of(), List.of("invalid-source"));
        }
        if (source.entries().size() > MAX_ENTRIES) r.add("too-many-entries");
        Set<String> seen = new HashSet<>();
        long total = 0;
        List<Entry> sorted = new ArrayList<>(source.entries());
        sorted.sort(Comparator.comparing(e -> e == null ? "" : String.valueOf(e.path())));
        for (Entry e : sorted) {
            if (e == null) { excluded.add(new Excluded("<null>", "null-entry")); continue; }
            String bad = pathRefusal(e.path());
            if (bad != null) { excluded.add(new Excluded(String.valueOf(e.path()), bad)); continue; }
            if (!seen.add(e.path())) { excluded.add(new Excluded(e.path(), "duplicate-path")); continue; }
            if (isSecretPath(e.path())) {
                excluded.add(new Excluded(e.path(), "credential-or-secret-always-excluded"));
                continue;
            }
            if (e.kind() == Kind.SYMLINK) { excluded.add(new Excluded(e.path(), "symlink-excluded")); continue; }
            if (e.kind() != Kind.FILE && e.kind() != Kind.DIR) {
                excluded.add(new Excluded(e.path(), "unknown-kind-fail-closed")); continue;
            }
            if (e.sizeBytes() < 0) { excluded.add(new Excluded(e.path(), "negative-size")); continue; }
            if (e.kind() == Kind.FILE) {
                if (e.sha256() == null || !SHA256.matcher(e.sha256()).matches()) {
                    excluded.add(new Excluded(e.path(), "missing-or-invalid-hash-fail-closed"));
                    continue;
                }
                if (e.sizeBytes() > MAX_EXPORT_FILE_BYTES) r.add("file-over-size-cap:" + e.path());
                try { total = Math.addExact(total, e.sizeBytes()); }
                catch (ArithmeticException ex) { r.add("size-overflow"); }
                hashes.put(e.path(), e.sha256());
            }
            included.add(e);
        }
        // Caps refuse the whole export; never silently truncate.
        if (total > MAX_EXPORT_TOTAL_BYTES) r.add("total-over-size-cap");
        if (!r.isEmpty()) {
            return new ExportManifest(MANIFEST_VERSION, source.id(), source.name(),
                List.of(), List.copyOf(excluded), total, Map.of(), List.copyOf(r));
        }
        return new ExportManifest(MANIFEST_VERSION, source.id(), source.name(),
            List.copyOf(included), List.copyOf(excluded), total,
            Map.copyOf(hashes), List.of());
    }

    // ---------- import ----------

    public static ImportResult validateImport(ExportManifest m,
            Set<String> existingIds, long freeBytes) {
        List<String> r = new ArrayList<>();
        if (m == null) return new ImportResult(false, List.of("null-manifest"), 0, 0);
        if (m.version() != MANIFEST_VERSION)
            r.add("unknown-manifest-version-refused:" + m.version());
        if (!validId(m.containerId())) r.add("invalid-container-id");
        else if (existingIds != null) {
            for (String id : existingIds)
                if (id != null && id.equalsIgnoreCase(m.containerId()))
                    r.add("id-already-exists-never-overwrite");
        }
        if (!validName(m.name())) r.add("invalid-name");
        if (m.included() == null) r.add("null-included");
        if (m.hashList() == null) r.add("null-hash-list");
        if (freeBytes < 0) r.add("negative-free-space");
        long total = 0; int count = 0;
        if (m.included() != null) {
            if (m.included().size() > MAX_ENTRIES) r.add("too-many-entries");
            Set<String> seen = new HashSet<>();
            for (Entry e : m.included()) {
                count++;
                if (e == null) { r.add("null-entry"); continue; }
                String bad = pathRefusal(e.path());
                if (bad != null) { r.add(bad + ":" + e.path()); continue; }
                if (!seen.add(e.path())) r.add("duplicate-path:" + e.path());
                if (e.kind() == Kind.SYMLINK) r.add("symlink-entry-rejected:" + e.path());
                else if (e.kind() != Kind.FILE && e.kind() != Kind.DIR)
                    r.add("unknown-kind-rejected:" + e.path());
                if (isSecretPath(e.path()))
                    r.add("credential-or-secret-in-import-rejected:" + e.path());
                if (e.sizeBytes() < 0) r.add("negative-size:" + e.path());
                else {
                    if (e.sizeBytes() > MAX_EXPORT_FILE_BYTES)
                        r.add("file-over-size-cap:" + e.path());
                    try { total = Math.addExact(total, e.sizeBytes()); }
                    catch (ArithmeticException ex) { r.add("size-overflow"); }
                }
                if (e.kind() == Kind.FILE) {
                    if (e.sha256() == null || !SHA256.matcher(e.sha256()).matches())
                        r.add("missing-or-invalid-hash:" + e.path());
                    else if (m.hashList() != null
                            && !e.sha256().equals(m.hashList().get(e.path())))
                        r.add("hash-list-mismatch:" + e.path());
                }
            }
            if (m.hashList() != null && m.hashList().size() !=
                    m.included().stream().filter(e -> e != null && e.kind() == Kind.FILE).count())
                r.add("hash-list-size-mismatch");
        }
        if (total > MAX_EXPORT_TOTAL_BYTES) r.add("total-over-size-cap");
        if (m.totalBytes() != total) r.add("declared-total-mismatch");
        long margin = Math.max(MARGIN_FLOOR_BYTES, total / 10);
        if (freeBytes >= 0 && total >= 0 && freeBytes < total + margin)
            r.add("insufficient-free-space-with-margin");
        return new ImportResult(r.isEmpty(), List.copyOf(r), total, count);
    }

    // ---------- Simple / Pro views ----------

    /** Simple: plain confirm only. No paths, hashes, or secret names. */
    public static String simpleConfirm(String action, String sourceName,
                                       String targetName, long bytes) {
        long mb = Math.max(1, (bytes + 1024 * 1024 - 1) / (1024 * 1024));
        return action + " '" + sourceName + "' as '" + targetName
            + "'? Needs about " + mb + " MB. Nothing existing is overwritten.";
    }

    /** Pro: detailed manifest view (included/excluded/hash/caps). */
    public static String proManifestView(ExportManifest m) {
        StringBuilder sb = new StringBuilder();
        sb.append("manifest v").append(m.version())
          .append(" container=").append(m.containerId())
          .append(" totalBytes=").append(m.totalBytes())
          .append(" capBytes=").append(MAX_EXPORT_TOTAL_BYTES)
          .append(" ok=").append(m.ok()).append('\n');
        for (Entry e : m.included())
            sb.append("INCLUDE ").append(e.path()).append(' ')
              .append(e.sizeBytes()).append(' ')
              .append(e.sha256() == null ? "-" : e.sha256()).append('\n');
        for (Excluded x : m.excluded())
            sb.append("EXCLUDE ").append(x.path()).append(' ')
              .append(x.reason()).append('\n');
        for (String refusal : m.refusals())
            sb.append("REFUSE ").append(refusal).append('\n');
        return sb.toString();
    }

    public static String view(Mode mode, String action, Container source,
                              String targetName, ExportManifest m) {
        if (mode == Mode.PRO) return proManifestView(m);
        return simpleConfirm(action, source.name(), targetName, m.totalBytes());
    }
}
