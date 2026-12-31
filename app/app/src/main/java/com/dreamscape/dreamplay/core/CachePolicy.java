package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Per-game cache plan for techniques 1-2: Box64 DynaCache, FEX DiskCache,
 * Fossilize, DXVK-Sarek state cache, Mesa/Turnip disk shader cache.
 *
 * <p>Safety rules from the study, enforced here:
 * <ul>
 *   <li>Every cache lives in a private per-game directory; paths are
 *       validated so a profile cannot escape the app-private root.</li>
 *   <li>Caps are far below upstream defaults on a 6 GB device
 *       (Box64's 2 GB default is refused here).</li>
 *   <li>Executable/derived caches (DynaCache, .foz SPIR-V, shader caches)
 *       are never shared, exported, or distributed: {@link #assertNotExportable}.</li>
 *   <li>Cache identity binds executable hash + options + CPU/GPU identity;
 *       any change invalidates ({@link #cacheKey}).</li>
 *   <li>Fossilize layer injection and shader warmup are opt-in per game and
 *       forced off for online/anti-cheat titles.</li>
 *   <li>FEX DiskCache requires FEX-2609+ and explicit opt-in (experimental,
 *       no upstream eviction: our cap + LRU plan applies).</li>
 * </ul>
 * Env names emitted are only those named in the study; the rest are
 * structured settings the launcher applies after device verification.
 * Device effect of every cache: NOT TESTED on OPPO A74 yet.
 */
public final class CachePolicy {
    private CachePolicy() {}

    public enum CacheKind { BOX64_DYNACACHE, FEX_DISKCACHE, FOSSILIZE, DXVK_STATE, MESA_SHADER }

    private static final Pattern GAME_ID = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    public static final long MB = 1024L * 1024L;

    /** Hard ceiling for any single cache on the 6 GB reference class. */
    public static final long MAX_SINGLE_CACHE_BYTES = 512 * MB;

    public record CacheSlot(CacheKind kind, String relativeDir, long capBytes,
                            boolean enabled, String disabledReason) {}

    public record Plan(String gameId, List<CacheSlot> slots,
                       Map<String, String> environment,
                       Map<String, String> settings) {
        public Plan {
            slots = List.copyOf(slots);
            environment = Map.copyOf(environment);
            settings = Map.copyOf(settings);
        }
        public CacheSlot slot(CacheKind kind) {
            for (CacheSlot s : slots) if (s.kind() == kind) return s;
            throw new IllegalArgumentException("no slot " + kind);
        }
        public long totalCapBytes() {
            long t = 0;
            for (CacheSlot s : slots) if (s.enabled()) t += s.capBytes();
            return t;
        }
    }

    /**
     * @param fexVersion e.g. "2609" or "2610"; null/older disables DiskCache
     * @param onlineAntiCheat true forces Fossilize injection off
     * @param warmupRequested user asked for shader warmup for this game
     */
    public static Plan plan(DeviceProfile device, String gameId, Engine engine,
                            String fexVersion, boolean fexOptIn,
                            boolean onlineAntiCheat, boolean warmupRequested,
                            boolean dynacacheReadOnly) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(engine, "engine");
        if (gameId == null || !GAME_ID.matcher(gameId).matches())
            throw new IllegalArgumentException("Invalid game id for cache path: " + gameId);
        boolean weak = device.totalRamMb() <= 6144;
        long dynacacheCap = (weak ? 256 : 512) * MB;
        long fexCap = (weak ? 512 : 1024) * MB;
        long dxvkCap = (weak ? 256 : 512) * MB;
        long mesaCap = (weak ? 512 : 1024) * MB; // below Mesa's 1 GB default on weak
        long fossilizeCap = 256 * MB;

        List<CacheSlot> slots = new ArrayList<>();
        Map<String, String> env = new LinkedHashMap<>();
        Map<String, String> settings = new LinkedHashMap<>();
        String base = "cache/" + gameId + "/";

        boolean box64 = engine == Engine.BOX64;
        slots.add(new CacheSlot(CacheKind.BOX64_DYNACACHE, base + "box64-dynacache",
                dynacacheCap, box64, box64 ? "" : "engine is not Box64"));
        if (box64) {
            settings.put("box64.dynacache.capBytes", Long.toString(dynacacheCap));
            settings.put("box64.dynacache.readOnly", Boolean.toString(dynacacheReadOnly));
            settings.put("box64.dynacache.dir", base + "box64-dynacache");
        }

        String fexReason = fexDiskCacheRejection(fexVersion, fexOptIn);
        boolean fexOn = engine == Engine.FEX && fexReason == null;
        slots.add(new CacheSlot(CacheKind.FEX_DISKCACHE, base + "fex-diskcache", fexCap,
                fexOn, engine != Engine.FEX ? "engine is not FEX" : (fexReason == null ? "" : fexReason)));
        if (fexOn) settings.put("fex.diskcache.capBytes", Long.toString(fexCap));

        boolean fossilizeOn = warmupRequested && !onlineAntiCheat;
        slots.add(new CacheSlot(CacheKind.FOSSILIZE, base + "fossilize", fossilizeCap,
                fossilizeOn,
                onlineAntiCheat ? "layer injection off for online/anti-cheat titles"
                        : (warmupRequested ? "" : "warmup not requested by user")));
        if (fossilizeOn) settings.put("fossilize.layer", "VK_LAYER_fossilize");

        slots.add(new CacheSlot(CacheKind.DXVK_STATE, base + "dxvk-state", dxvkCap, true, ""));
        env.put("DXVK_STATE_CACHE_PATH", base + "dxvk-state");
        settings.put("dxvk.stateCache.capBytes", Long.toString(dxvkCap));
        settings.put("dxvk.dyasync", "1"); // Sarek default; effect NOT TESTED on 610

        slots.add(new CacheSlot(CacheKind.MESA_SHADER, base + "mesa-shader", mesaCap, true, ""));
        env.put("MESA_SHADER_CACHE_DIR", base + "mesa-shader");
        env.put("MESA_DISK_CACHE_SINGLE_FILE", "1");
        settings.put("mesa.shaderCache.maxSizeBytes", Long.toString(mesaCap));
        settings.put("mesa.shaderCache.showStats", "1"); // hit/miss measurement gate

        return new Plan(gameId, slots, env, settings);
    }

    /** Null if FEX DiskCache may be enabled, else the plain reason. */
    public static String fexDiskCacheRejection(String fexVersion, boolean optIn) {
        if (!optIn) return "experimental: needs explicit per-game opt-in";
        if (fexVersion == null || fexVersion.isBlank())
            return "FEX version unknown; DiskCache needs FEX-2609+";
        String digits = fexVersion.replaceAll("[^0-9]", "");
        int v;
        try { v = Integer.parseInt(digits); }
        catch (NumberFormatException e) { return "unparseable FEX version: " + fexVersion; }
        if (v < 2609) return "FEX " + fexVersion + " predates DiskCache (needs 2609+)";
        return null;
    }

    /**
     * Cache identity: bound to the executable, the translation options and
     * the CPU/GPU identity. Any change produces a different key, so stale
     * translated code is never reused across binaries or devices.
     */
    public static String cacheKey(String executableSha256, String optionsFingerprint,
                                  String cpuIdentity, String gpuIdentity) {
        if (executableSha256 == null || !SHA256.matcher(executableSha256).matches())
            throw new IllegalArgumentException("executableSha256 must be a SHA-256 hex digest");
        String material = executableSha256 + "|" + nullToEmpty(optionsFingerprint)
                + "|" + nullToEmpty(cpuIdentity) + "|" + nullToEmpty(gpuIdentity);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s.trim(); }

    /** Derived/executable caches must never leave the device. Always throws. */
    public static void assertNotExportable(CacheKind kind) {
        throw new IllegalStateException(kind
                + " cache is derived from the user's game and stays on this device; "
                + "it is never shared, uploaded, or distributed");
    }

    /** A cache file entry for eviction planning. */
    public record CacheFile(String name, long sizeBytes, long lastUsedEpochMilli) {
        public CacheFile {
            if (name == null || name.isBlank() || name.contains("/") || name.contains("\\")
                    || name.contains(".."))
                throw new IllegalArgumentException("Invalid cache file name: " + name);
            if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be >= 0");
        }
    }

    /** LRU eviction: names to delete so total size fits the cap. Oldest first. */
    public static List<String> evictionPlan(List<CacheFile> files, long capBytes) {
        Objects.requireNonNull(files, "files");
        if (capBytes < 0) throw new IllegalArgumentException("capBytes must be >= 0");
        long total = 0;
        for (CacheFile f : files) total += f.sizeBytes();
        if (total <= capBytes) return List.of();
        List<CacheFile> sorted = new ArrayList<>(files);
        sorted.sort(Comparator.comparingLong(CacheFile::lastUsedEpochMilli)
                .thenComparing(CacheFile::name));
        List<String> out = new ArrayList<>();
        for (CacheFile f : sorted) {
            if (total <= capBytes) break;
            out.add(f.name());
            total -= f.sizeBytes();
        }
        return List.copyOf(out);
    }

    /** Validate a user/profile-supplied cap against the hard ceiling. */
    public static long validateCap(long requestedBytes) {
        if (requestedBytes <= 0) throw new IllegalArgumentException("cache cap must be > 0");
        if (requestedBytes > MAX_SINGLE_CACHE_BYTES)
            throw new IllegalArgumentException("cache cap " + requestedBytes
                    + " exceeds the " + MAX_SINGLE_CACHE_BYTES
                    + " byte ceiling for this device class (upstream 2 GB defaults are refused)");
        return requestedBytes;
    }
}
