package com.dreamscape.dreamplay.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Persists the current compat profile and the last known-good one, with
 * instant rollback.
 *
 * <p>Conflict rule: every write carries the revision the caller last saw
 * (optimistic concurrency). If the store has moved on, the write is refused
 * with {@link ConflictException} — a save conflict is never silently
 * resolved by overwriting. Revision 0 means "I expect an empty slot".
 * A corrupted slot file is likewise never overwritten silently.
 *
 * <p>Writes are atomic (temp file + rename) so a crash mid-save cannot
 * leave a half-written profile behind.
 */
public final class LastGoodStore {
    private final Path directory;
    private final Path currentFile;
    private final Path lastGoodFile;

    public LastGoodStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.currentFile = directory.resolve("current.json");
        this.lastGoodFile = directory.resolve("last-good.json");
    }

    /** A stored profile plus its revision and save time. */
    public record Stored(CompatProfile profile, long revision, long savedAtEpochMilli) {}

    /** The store changed since the caller read it; nothing was overwritten. */
    public static final class ConflictException extends IOException {
        private final long expectedRevision;
        private final long actualRevision;
        public ConflictException(String slot, long expectedRevision, long actualRevision) {
            super("Save conflict on " + slot + ": expected revision " + expectedRevision
                    + " but store is at revision " + actualRevision
                    + ". Reload and retry; nothing was overwritten.");
            this.expectedRevision = expectedRevision;
            this.actualRevision = actualRevision;
        }
        public long expectedRevision() { return expectedRevision; }
        public long actualRevision() { return actualRevision; }
    }

    public Optional<Stored> loadCurrent() throws IOException { return load(currentFile); }
    public Optional<Stored> loadLastGood() throws IOException { return load(lastGoodFile); }

    public long currentRevision() throws IOException {
        return loadCurrent().map(Stored::revision).orElse(0L);
    }

    public long lastGoodRevision() throws IOException {
        return loadLastGood().map(Stored::revision).orElse(0L);
    }

    /** Save a new current profile. {@code expectedRevision} must match the store. */
    public synchronized Stored saveCurrent(CompatProfile profile, long expectedRevision) throws IOException {
        return save(currentFile, "current", profile, expectedRevision);
    }

    /** Promote the current profile to last-good (call after a successful launch). */
    public synchronized Stored markCurrentAsGood(long expectedLastGoodRevision) throws IOException {
        Stored current = loadCurrent()
                .orElseThrow(() -> new IOException("No current profile to mark as good"));
        return save(lastGoodFile, "last-good", current.profile(), expectedLastGoodRevision);
    }

    /** Save a profile directly as last-good (e.g. a preset known to work). */
    public synchronized Stored saveLastGood(CompatProfile profile, long expectedRevision) throws IOException {
        return save(lastGoodFile, "last-good", profile, expectedRevision);
    }

    /**
     * Instant rollback: current becomes the last-good profile.
     * Refuses (conflict) if current changed since the caller read it.
     */
    public synchronized Stored rollbackToLastGood(long expectedCurrentRevision) throws IOException {
        Stored good = loadLastGood()
                .orElseThrow(() -> new IOException("No last-good profile to roll back to"));
        return save(currentFile, "current", good.profile(), expectedCurrentRevision);
    }

    private Stored save(Path file, String slot, CompatProfile profile, long expectedRevision) throws IOException {
        Objects.requireNonNull(profile, "profile");
        long actual = load(file).map(Stored::revision).orElse(0L);
        if (actual != expectedRevision) throw new ConflictException(slot, expectedRevision, actual);
        Stored stored = new Stored(profile, actual + 1, System.currentTimeMillis());
        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("revision", stored.revision());
        wrapper.put("savedAtEpochMilli", stored.savedAtEpochMilli());
        wrapper.put("profile", profile.toJsonMap());
        Files.createDirectories(directory);
        Path tmp = Files.createTempFile(directory, slot + "-", ".tmp");
        try {
            Files.write(tmp, JsonMini.stringify(wrapper).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
        return stored;
    }

    @SuppressWarnings("unchecked")
    private Optional<Stored> load(Path file) throws IOException {
        if (!Files.exists(file)) return Optional.empty();
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        try {
            Map<String, Object> wrapper = JsonMini.parseObject(text);
            Object revision = wrapper.get("revision");
            Object savedAt = wrapper.get("savedAtEpochMilli");
            Object profile = wrapper.get("profile");
            if (!(revision instanceof Long rev) || !(savedAt instanceof Long at)
                    || !(profile instanceof Map)) {
                throw new IOException("Corrupted store file (bad wrapper): " + file
                        + ". Refusing to overwrite it silently.");
            }
            return Optional.of(new Stored(
                    CompatProfile.fromJsonMap((Map<String, Object>) profile), rev, at));
        } catch (IllegalArgumentException e) {
            throw new IOException("Corrupted store file: " + file + " (" + e.getMessage()
                    + "). Refusing to overwrite it silently.", e);
        }
    }
}
