package com.dreamscape.dreamplay.mods;

import com.dreamscape.dreamplay.core.WasmPluginPolicy;
import com.dreamscape.dreamplay.core.WasmPluginPolicy.Capability;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Runtime side of the sandbox: every host call a plugin makes passes here.
 * Capability is re-checked per call (revocation is immediate, no restart),
 * fuel and wall-clock quotas are charged per call, storage is confined to
 * the plugin's own directory under a byte quota, and network fetch is
 * confined to the manifest's exact host allowlist. Repeated violations
 * disable the plugin.
 *
 * <p>Network transport itself is injected ({@link Fetcher}); this gate
 * decides <i>whether</i> a fetch may happen and to exactly which host.
 * The default fetcher refuses — no network exists unless the app wires one.
 */
public final class HostGate {

    public static final class Violation extends RuntimeException {
        public Violation(String msg) { super(msg); }
    }

    @FunctionalInterface
    public interface Fetcher { byte[] fetch(String host, String path) throws IOException; }

    static final int MAX_STRIKES = 3;
    static final int MAX_NOTIFICATION_CHARS = 200;
    static final int MAX_FETCH_BYTES = 1024 * 1024;
    private static final Set<String> GAME_METADATA_KEYS =
            Set.of("title", "version", "platform", "engine");
    private static final Set<String> SAVE_METADATA_KEYS =
            Set.of("slot_count", "last_played_epoch", "playtime_minutes");
    // Fuel cost per host call; a call that would overrun the budget never runs.
    private static final Map<Capability, Long> FUEL_COST = Map.of(
            Capability.READ_GAME_METADATA, 100L,
            Capability.READ_SAVE_METADATA, 100L,
            Capability.WRITE_OWN_STORAGE, 1_000L,
            Capability.SHOW_NOTIFICATION, 500L,
            Capability.NETWORK, 10_000L);

    private final WasmPluginPolicy.PluginManifest manifest;
    private final WasmPluginPolicy.Decision decision;
    private final Path storageDir;
    private final Map<String, String> gameMetadata;
    private final Map<String, String> saveMetadata;
    private final Fetcher fetcher;
    private final LongSupplier clockMillis;
    private final List<String> notifications = new ArrayList<>();

    private boolean revoked;
    private int strikes;
    private long fuelRemaining;
    private long deadlineMillis = Long.MAX_VALUE;

    public HostGate(WasmPluginPolicy.PluginManifest manifest,
                    WasmPluginPolicy.Decision decision,
                    Path storageRoot,
                    Map<String, String> gameMetadata,
                    Map<String, String> saveMetadata,
                    Fetcher fetcher) throws IOException {
        this(manifest, decision, storageRoot, gameMetadata, saveMetadata,
                fetcher, System::currentTimeMillis);
    }

    HostGate(WasmPluginPolicy.PluginManifest manifest,
             WasmPluginPolicy.Decision decision,
             Path storageRoot,
             Map<String, String> gameMetadata,
             Map<String, String> saveMetadata,
             Fetcher fetcher, LongSupplier clockMillis) throws IOException {
        this.manifest = Objects.requireNonNull(manifest);
        this.decision = Objects.requireNonNull(decision);
        // One directory per plugin id; the id pattern forbids traversal.
        this.storageDir = storageRoot.toAbsolutePath().normalize()
                .resolve(manifest.id());
        Files.createDirectories(storageDir);
        if (Files.isSymbolicLink(storageDir))
            throw new IllegalArgumentException("Plugin storage dir is a symlink");
        this.gameMetadata = Map.copyOf(gameMetadata);
        this.saveMetadata = Map.copyOf(saveMetadata);
        this.fetcher = fetcher != null ? fetcher
                : (host, path) -> { throw new IOException("No network transport wired"); };
        this.clockMillis = clockMillis;
    }

    /** Begin one plugin invocation: fresh fuel + wall-clock budget. */
    public void beginCall() {
        checkAlive();
        fuelRemaining = manifest.fuelPerCall();
        deadlineMillis = clockMillis.getAsLong() + manifest.runtimeMsPerCall();
    }

    /** Immediate revocation (ACCEPTANCE §7): all further calls are refused. */
    public void revoke() { revoked = true; }
    public boolean isDisabled() { return revoked || strikes >= MAX_STRIKES; }
    public int strikes() { return strikes; }
    public List<String> notifications() { return List.copyOf(notifications); }

    public String readGameMetadata(String key) {
        charge(Capability.READ_GAME_METADATA);
        if (!GAME_METADATA_KEYS.contains(key))
            throw violation("Game metadata key not offered: " + key);
        return gameMetadata.getOrDefault(key, "");
    }

    public String readSaveMetadata(String key) {
        charge(Capability.READ_SAVE_METADATA);
        if (!SAVE_METADATA_KEYS.contains(key))
            throw violation("Save metadata key not offered: " + key);
        return saveMetadata.getOrDefault(key, "");
    }

    public void storageWrite(String key, byte[] data) throws IOException {
        charge(Capability.WRITE_OWN_STORAGE);
        Objects.requireNonNull(data);
        Path dst = storagePath(key);
        long quota = (long) manifest.storageKb() * 1024;
        long projected = storageUsedBytes()
                - (Files.isRegularFile(dst) ? Files.size(dst) : 0) + data.length;
        if (projected > quota)
            throw violation("Storage quota exceeded: " + projected
                    + " > " + quota + " bytes");
        Files.createDirectories(dst.getParent());
        Path tmp = dst.resolveSibling(".tmp-" + UUID.randomUUID());
        Files.write(tmp, data);
        Files.move(tmp, dst, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    public byte[] storageRead(String key) throws IOException {
        charge(Capability.WRITE_OWN_STORAGE);
        Path src = storagePath(key);
        if (!Files.isRegularFile(src)) return new byte[0];
        return Files.readAllBytes(src);
    }

    public void notify(String message) {
        charge(Capability.SHOW_NOTIFICATION);
        if (message == null || message.length() > MAX_NOTIFICATION_CHARS
                || message.chars().anyMatch(ch -> ch < 0x20 && ch != '\n'))
            throw violation("Notification refused (length/control chars)");
        notifications.add(message);
    }

    public byte[] netFetch(String host, String path) throws IOException {
        charge(Capability.NETWORK);
        // Exact allowlist only: no subdomains, no userinfo/port smuggling,
        // no IP literals, no case tricks (manifest hosts are lowercase).
        if (host == null || !manifest.networkHosts().contains(host))
            throw violation("Network host not in allowlist: " + host);
        if (path == null || !path.startsWith("/") || path.contains("..")
                || path.contains("\\") || path.chars().anyMatch(ch -> ch <= 0x20))
            throw violation("Network path refused: " + path);
        byte[] body = fetcher.fetch(host, path);
        if (body != null && body.length > MAX_FETCH_BYTES)
            throw violation("Fetch response exceeds " + MAX_FETCH_BYTES + " bytes");
        return body == null ? new byte[0] : body;
    }

    // ---- internals -------------------------------------------------------

    private void checkAlive() {
        if (revoked) throw new Violation("Plugin revoked");
        if (strikes >= MAX_STRIKES)
            throw new Violation("Plugin disabled after " + strikes + " violations");
    }

    private Violation violation(String msg) {
        strikes++;
        return new Violation(msg + " (strike " + strikes + "/" + MAX_STRIKES + ")");
    }

    private void charge(Capability needed) {
        checkAlive();
        if (!decision.mayUse(needed))
            throw violation("Capability not granted: " + needed);
        if (clockMillis.getAsLong() > deadlineMillis)
            throw violation("Runtime quota exceeded ("
                    + manifest.runtimeMsPerCall() + " ms per call)");
        long cost = FUEL_COST.getOrDefault(needed, 1_000L);
        if (cost > fuelRemaining)
            throw violation("Fuel quota exceeded for this call");
        fuelRemaining -= cost;
    }

    private Path storagePath(String key) {
        if (key == null || key.isEmpty() || key.length() > 128
                || key.startsWith("/") || key.contains("\\")
                || key.chars().anyMatch(ch -> ch < 0x20))
            throw violation("Storage key refused: " + key);
        for (String seg : key.split("/"))
            if (seg.isEmpty() || seg.equals(".") || seg.equals(".."))
                throw violation("Storage key traversal refused: " + key);
        Path p = storageDir.resolve(key).normalize();
        if (!p.startsWith(storageDir))
            throw violation("Storage key escapes plugin storage: " + key);
        // No symlink components may redirect the write outside.
        Path cur = storageDir;
        for (Path seg : storageDir.relativize(p)) {
            cur = cur.resolve(seg);
            if (Files.isSymbolicLink(cur))
                throw violation("Storage path contains a symlink: " + key);
        }
        return p;
    }

    private long storageUsedBytes() throws IOException {
        try (var s = Files.walk(storageDir)) {
            long total = 0;
            for (Path p : s.filter(Files::isRegularFile).toList())
                if (!Files.isSymbolicLink(p)) total += Files.size(p);
            return total;
        }
    }

    /** UTF-8 helper for callers/tests. */
    public static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
