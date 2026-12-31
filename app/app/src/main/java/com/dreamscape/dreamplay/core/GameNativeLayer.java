package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DreamPlay H — GameNative-inspired behaviours, original Java implementation.
 *
 * <p>No GameNative code, assets, text, or data are copied: per-file
 * only/or-later scope for the GameNative app code is NOT VERIFIED, so every
 * behaviour here is reimplemented from the textual exploration report
 * (docs/GAMENATIVE-LICENCE-AUDIT-H.md). Closed components, analytics,
 * membership/payment, Anti-Cheat mode, and every protection bypass are
 * excluded by construction — the validators below reject them.
 */
public final class GameNativeLayer {

    private GameNativeLayer() {}

    // ---- GPU rules (area 7) ----

    public record GpuProfile(String family, String dxvk, String renderer,
                             boolean allowModernDefaults, boolean allowLsfg,
                             boolean allowGamescopeDrm) {}

    public static GpuProfile gpuProfile(String gpuName) {
        Matcher m = Pattern.compile("adreno\\D*(\\d{3})")
                .matcher(gpuName == null ? "" : gpuName.toLowerCase(Locale.ROOT));
        if (m.find()) {
            int series = Integer.parseInt(m.group(1));
            if (series >= 600 && series < 700)
                return new GpuProfile("adreno-6xx", "1.11.1-sarek", "xserver",
                        false, false, false);
            if (series >= 700)
                return new GpuProfile("adreno-7xx+", "2.x", "gamescope",
                        true, true, true);
        }
        return new GpuProfile("other", "wined3d", "xserver", false, false, false);
    }

    // ---- Config transfer (area 3) ----

    public static final Set<String> ALLOWED_FIELDS = Set.of(
            "screen_width", "screen_height", "dxvk", "vkd3d", "turnip",
            "box64_preset", "fex_preset", "audio", "env", "working_dir",
            "executable", "variant");
    public static final Set<String> FORBIDDEN_KEYS = Set.of(
            "anti_cheat_mode", "anticheat", "analytics", "telemetry",
            "membership", "payment", "libredirect", "steambootstrap");

    public static Map<String, Object> validateConfig(Map<String, Object> cfg) {
        Objects.requireNonNull(cfg, "config");
        for (String key : cfg.keySet()) {
            String k = key.toLowerCase(Locale.ROOT);
            if (FORBIDDEN_KEYS.contains(k))
                throw new IllegalArgumentException("forbidden field: " + key);
            if (!ALLOWED_FIELDS.contains(key))
                throw new IllegalArgumentException("unknown field: " + key);
        }
        Object variant = cfg.get("variant");
        if (variant != null && !variant.equals("bionic") && !variant.equals("glibc"))
            throw new IllegalArgumentException("variant must be bionic or glibc");
        for (String k : List.of("screen_width", "screen_height")) {
            Object v = cfg.get(k);
            if (v != null && (!(v instanceof Number n)
                    || n.intValue() < 320 || n.intValue() > 7680))
                throw new IllegalArgumentException(k + " out of range");
        }
        return new LinkedHashMap<>(cfg);
    }

    /** Canonical export: sorted keys, compact — the signed-config hash input. */
    public static String exportConfig(Map<String, Object> cfg) {
        Map<String, Object> valid = validateConfig(cfg);
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : new TreeMap<>(valid).entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":");
            Object v = e.getValue();
            if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append('"').append(String.valueOf(v)
                    .replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return sb.append('}').toString();
    }

    public static Map<String, Object> importConfig(String text) {
        return validateConfig(JsonMini.parseObject(text));
    }

    // ---- Known / community config (areas 1, 2) ----

    public record KnownConfig(String gameId, String gpuFamily,
                              Map<String, Object> config, boolean signed,
                              String sha256, List<String> components) {}

    public record ResolvedConfig(Map<String, Object> config,
                                 List<String> missingComponents) {}

    private static void checkSigned(KnownConfig kc) {
        if (!kc.signed())
            throw new IllegalArgumentException(
                    "unsigned community/known config rejected");
        if (kc.sha256() == null || !kc.sha256().matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("config hash missing/invalid");
        if (!sha256Hex(exportConfig(kc.config())).equals(kc.sha256()))
            throw new IllegalArgumentException("config hash mismatch");
    }

    public static ResolvedConfig resolveKnownConfig(KnownConfig kc, String gpuName,
                                                    Set<String> installed) {
        checkSigned(kc);
        Map<String, Object> cfg = validateConfig(kc.config());
        GpuProfile prof = gpuProfile(gpuName);
        if (prof.family().equals("adreno-6xx")) {
            cfg.put("dxvk", prof.dxvk());
            cfg.remove("vkd3d");
        }
        List<String> missing = new ArrayList<>();
        for (String c : kc.components()) if (!installed.contains(c)) missing.add(c);
        return new ResolvedConfig(cfg, missing);
    }

    public static List<KnownConfig> communitySearch(List<KnownConfig> catalog,
                                                    String query, String gpuFamily) {
        String q = query.toLowerCase(Locale.ROOT);
        List<KnownConfig> out = new ArrayList<>();
        for (KnownConfig kc : catalog)
            if (kc.signed() && kc.gpuFamily().equals(gpuFamily)
                    && kc.gameId().toLowerCase(Locale.ROOT).contains(q))
                out.add(kc);
        return out;
    }

    /** Compare-before-apply: key -> [current, proposed] for changed keys. */
    public static Map<String, List<Object>> configDiff(Map<String, Object> current,
                                                       Map<String, Object> proposed) {
        Set<String> keys = new HashSet<>(current.keySet());
        keys.addAll(proposed.keySet());
        Map<String, List<Object>> out = new TreeMap<>();
        for (String k : keys)
            if (!Objects.equals(current.get(k), proposed.get(k)))
                out.put(k, java.util.Arrays.asList(current.get(k), proposed.get(k)));
        return out;
    }

    // ---- Source lifecycle (areas 4, 12) ----

    public static final Set<String> EXCLUDED_SOURCES = Set.of(
            "amazon_direct", "steam_cloud_direct", "epic_official",
            "ea", "ubisoft", "rockstar");
    public static final Set<String> ALLOWED_SOURCES = Set.of(
            "custom", "gog_offline", "steam_display");

    public static final class SourceLifecycle {
        private static final Map<String, Set<String>> NEXT = Map.of(
                "not_installed", Set.of("installing"),
                "installing", Set.of("ready", "failed"),
                "ready", Set.of("running", "installing"),
                "running", Set.of("ready"),
                "failed", Set.of("installing"));
        private final String source;
        private String state = "not_installed";

        public SourceLifecycle(String source) {
            if (EXCLUDED_SOURCES.contains(source))
                throw new IllegalArgumentException(
                        "source excluded pending terms/official path: " + source);
            if (!ALLOWED_SOURCES.contains(source))
                throw new IllegalArgumentException("unknown source: " + source);
            this.source = source;
        }
        public String source() { return source; }
        public String state() { return state; }
        public String move(String to) {
            if (!NEXT.getOrDefault(state, Set.of()).contains(to))
                throw new IllegalArgumentException(
                        "illegal transition " + state + " -> " + to);
            state = to;
            return state;
        }
    }

    // ---- Custom games (area 5, idea 14) ----

    public record CustomGame(String executable, String sidecar, String icon,
                             String workingDir) {}

    public static CustomGame scanCustomGame(List<String> files) {
        List<String> exes = new ArrayList<>();
        String sidecar = null, icon = null;
        for (String f : files) {
            String low = f.toLowerCase(Locale.ROOT);
            if (low.endsWith(".exe") && !Pattern
                    .compile("(unins|setup|install|redist|vcredist)").matcher(low).find())
                exes.add(f);
            if (f.endsWith(".dreamplay.json")) sidecar = f;
            if (low.endsWith(".ico") || low.endsWith(".png")) icon = f;
        }
        if (exes.isEmpty())
            throw new IllegalArgumentException("no game executable found");
        exes.sort(Comparator.comparingInt(String::length));
        String exe = exes.get(0);
        int slash = exe.lastIndexOf('/');
        return new CustomGame(exe, sidecar, icon,
                slash >= 0 ? exe.substring(0, slash) : ".");
    }

    public static String artworkChoice(String userKey, String localImage) {
        if (localImage != null && !localImage.isBlank()) return "local:" + localImage;
        if (userKey != null && !userKey.isBlank()) return "remote:user-key";
        return "local:placeholder";
    }

    // ---- Component manifest (area 6, ideas 5, 12) ----

    public record Component(String name, String version, String sha256,
                            List<String> mirrors) {}

    public static boolean verifyComponent(Component comp, byte[] payload) {
        return sha256Hex(payload).equals(comp.sha256());
    }

    public static final class MirrorHealth {
        private final Map<String, Double> cooldownUntil = new HashMap<>();
        public List<String> order(Component comp, double now) {
            List<String> out = new ArrayList<>(comp.mirrors());
            out.sort(Comparator.comparing(
                    m -> cooldownUntil.getOrDefault(m, 0.0) > now));
            return out;
        }
        public void fail(String mirror, double now) { fail(mirror, now, 300.0); }
        public void fail(String mirror, double now, double cooldown) {
            cooldownUntil.put(mirror, now + cooldown);
        }
    }

    public record UpgradePlan(Map<String, Map<String, String>> upgrade,
                              List<String> skippedRunning) {}

    public static UpgradePlan upgradePlan(Map<String, String> current,
                                          Map<String, String> target,
                                          Set<String> running) {
        Map<String, Map<String, String>> plan = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        for (Map.Entry<String, String> e : target.entrySet()) {
            if (running.contains(e.getKey())) skipped.add(e.getKey());
            else if (!Objects.equals(current.get(e.getKey()), e.getValue())) {
                Map<String, String> step = new LinkedHashMap<>();
                step.put("from", current.get(e.getKey()));
                step.put("to", e.getValue());
                step.put("revert_to", current.get(e.getKey()));
                plan.put(e.getKey(), step);
            }
        }
        return new UpgradePlan(plan, skipped);
    }

    // ---- Input (area 8, ideas 8, 9) ----

    public static final class InputProfile {
        private final String gameId;
        private final Map<String, String> bindings = new LinkedHashMap<>();
        private boolean shooterMode;
        private boolean visible = true;

        private InputProfile(String gameId) { this.gameId = gameId; }
        public static InputProfile autoCreate(String gameId) {
            InputProfile p = new InputProfile(gameId);
            p.bindings.put("A", "space");
            p.bindings.put("B", "esc");
            p.bindings.put("stick", "wasd");
            return p;
        }
        public String gameId() { return gameId; }
        public Map<String, String> bindings() { return bindings; }
        public boolean visible() { return visible; }
        public void setShooterMode(boolean on) { shooterMode = on; }
        public void editInGame(String control, String action) {
            bindings.put(control, action);
        }
        public void onGamepad(boolean connected) { visible = !connected; }
        public double[] relativeMouse(double dx, double dy) {
            return relativeMouse(dx, dy, 40.0);
        }
        public double[] relativeMouse(double dx, double dy, double cap) {
            if (!shooterMode) return new double[]{0.0, 0.0};
            return new double[]{Math.max(-cap, Math.min(cap, dx)),
                    Math.max(-cap, Math.min(cap, dy))};
        }
    }

    public static int keyboardLift(int keyboardHeight, int inputBottom) {
        return Math.max(0, keyboardHeight - inputBottom);
    }

    // ---- Audio / display gates (areas 9, 10, 11) ----

    public static String audioChoice(boolean measuredGnaudioOk) {
        return measuredGnaudioOk ? "gnaudio" : "pulseaudio";
    }

    public record DisplayGate(String renderer, boolean gamescopeDrmCandidate,
                              boolean lsfgCandidate, String losslessDll) {}

    public static DisplayGate displayGate(String gpuName) {
        GpuProfile prof = gpuProfile(gpuName);
        return new DisplayGate(prof.renderer(), prof.allowGamescopeDrm(),
                prof.allowLsfg(), "excluded-proprietary-user-file");
    }

    // ---- Ideas 1-4, 6, 7 ----

    public static String compatBadge(int reportsOk, int reportsTotal) {
        if (reportsTotal == 0) return "unknown";
        double r = (double) reportsOk / reportsTotal;
        return r >= 0.8 ? "good" : r >= 0.4 ? "mixed" : "broken";
    }

    public static List<String> brokenList(Collection<String> reports) {
        return brokenList(reports, 3);
    }

    public static List<String> brokenList(Collection<String> reports, int minReports) {
        Map<String, Integer> counts = new HashMap<>();
        for (String r : reports)
            if (r != null && !r.isBlank()) counts.merge(r, 1, Integer::sum);
        List<String> out = new ArrayList<>();
        counts.forEach((g, n) -> { if (n >= minReports) out.add(g); });
        out.sort(String::compareTo);
        return out;
    }

    public static final class FixLog {
        private final String gameId;
        private final Set<String> done = new HashSet<>();
        public FixLog(String gameId) { this.gameId = gameId; }
        public String gameId() { return gameId; }
        public void mark(String step) { done.add(step); }
        public List<String> pending(List<String> steps) {
            List<String> out = new ArrayList<>();
            for (String s : steps) if (!done.contains(s)) out.add(s);
            return out;
        }
    }

    public static final class SaveSync {
        private final List<String> queue = new ArrayList<>();
        private final List<String> backups = new ArrayList<>();
        public String backupThenQueue(String saveId, boolean online) {
            backups.add(saveId + ".bak");
            if (online) return "uploaded";
            queue.add(saveId);
            return "deferred";
        }
        public List<String> flush() {
            List<String> out = new ArrayList<>(queue);
            queue.clear();
            return out;
        }
        public List<String> backups() { return List.copyOf(backups); }
    }

    public record PrefixRebuild(boolean rebuild, List<String> preserve,
                                String from, String to) {}

    public static PrefixRebuild prefixRebuildPlan(String oldProton, String newProton) {
        if (Objects.equals(oldProton, newProton))
            return new PrefixRebuild(false, List.of(), oldProton, newProton);
        return new PrefixRebuild(true, List.of("user.reg", "drive_c/users"),
                oldProton, newProton);
    }

    public static String cacheKey(String gameId, String component, String version) {
        return sha256Hex(gameId + "|" + component + "|" + version).substring(0, 16);
    }

    public static boolean cacheWithinCap(int usedMb, int capMb) {
        return usedMb >= 0 && usedMb <= capMb;
    }

    // ---- Installer / Java (ideas 10, 11) ----

    public record InstallerPlan(String drive, String executable,
                                String workingDir, boolean sameContainer) {}

    public static InstallerPlan installerPlan(String drive, String exePath) {
        if (!drive.equals("A:") && !drive.equals("D:"))
            throw new IllegalArgumentException(
                    "installer target must be A: or D: inside the container");
        if (!exePath.toLowerCase(Locale.ROOT).endsWith(".exe"))
            throw new IllegalArgumentException("executable not verified");
        int slash = exePath.lastIndexOf('/');
        return new InstallerPlan(drive, exePath,
                slash >= 0 ? exePath.substring(0, slash) : drive, true);
    }

    public record JavaPreset(int bits, String translator, String graphics,
                             boolean workingDirRequired) {}

    public static JavaPreset javaPreset(int bits, String gpuName) {
        GpuProfile prof = gpuProfile(gpuName);
        return new JavaPreset(bits, bits == 32 ? "box64-wow64" : "box64",
                prof.family().equals("adreno-6xx") ? "wined3d" : prof.dxvk(), true);
    }

    public record JniDiagnosis(String exception, List<String> hints, String fix) {}

    public static JniDiagnosis jniDiagnosis(String log) {
        String text = log == null ? "" : log;
        Matcher m = Pattern.compile("((?:java|javax|sun)\\.[\\w.$]+(?:Exception|Error)[^\\n]*)")
                .matcher(text);
        String cause = m.find() ? m.group(1).trim()
                : "NOT VERIFIED: full log needed";
        List<String> hints = new ArrayList<>();
        if (text.contains("UnsatisfiedLinkError"))
            hints.add("native library architecture mismatch (32/64-bit)");
        if (text.contains("UnsupportedClassVersionError"))
            hints.add("Java version mismatch");
        if (text.contains("NoClassDefFoundError")
                || text.contains("ClassNotFoundException"))
            hints.add("working directory or incomplete install");
        return new JniDiagnosis(cause, hints,
                hints.isEmpty() ? "capture full log, then re-check" : hints.get(0));
    }

    // ---- Channels (idea 13) ----

    public static boolean channelUpdateAllowed(String channel, int saveFormat,
                                               int appSaveFormat) {
        if (!channel.equals("stable") && !channel.equals("prerelease"))
            throw new IllegalArgumentException("unknown channel");
        return saveFormat <= appSaveFormat;
    }

    // ---- helpers ----

    public static String sha256Hex(String text) {
        return sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
