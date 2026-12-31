package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypted sync model: AES-256-GCM with a PBKDF2-HMAC-SHA256 passphrase key
 * ({@code javax.crypto} only). The sync transport (user's own storage) only
 * ever sees ciphertext; metadata that must not be tampered with
 * (version, base revision, device id) is bound as GCM associated data.
 *
 * <p>Conflict rule, same as {@link LastGoodStore}: if both sides changed
 * since the last sync, that is a <b>conflict to surface</b>, never a silent
 * overwrite. {@link #assess} only classifies; resolving requires an explicit
 * user choice via {@link #resolutionPlan}.
 */
public final class EncryptedSync {
    private EncryptedSync() {}

    public static final int ENVELOPE_VERSION = 1;
    public static final int DEFAULT_ITERATIONS = 210_000;
    public static final int MIN_ITERATIONS = 100_000;
    public static final int MAX_PLAINTEXT_BYTES = 4 * 1024 * 1024;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int KEY_BITS = 256;
    private static final int TAG_BITS = 128;
    private static final Set<String> ENVELOPE_KEYS = Set.of(
            "version", "iterations", "saltBase64", "ivBase64", "ciphertextBase64",
            "baseRevision", "deviceId", "createdAtEpochMilli");

    /** Wrong passphrase or tampered ciphertext/metadata. Nothing is returned. */
    public static final class DecryptionException extends SecurityException {
        public DecryptionException(String message) { super(message); }
        public DecryptionException(String message, Throwable cause) { super(message, cause); }
    }

    public record Envelope(int version, int iterations, byte[] salt, byte[] iv,
                           byte[] ciphertext, long baseRevision, String deviceId,
                           long createdAtEpochMilli) {
        public Envelope {
            if (version != ENVELOPE_VERSION)
                throw new IllegalArgumentException("Unsupported sync envelope version: " + version);
            if (iterations < MIN_ITERATIONS)
                throw new IllegalArgumentException(
                        "PBKDF2 iterations below minimum " + MIN_ITERATIONS + ": " + iterations);
            Objects.requireNonNull(salt, "salt");
            Objects.requireNonNull(iv, "iv");
            Objects.requireNonNull(ciphertext, "ciphertext");
            if (salt.length < 16) throw new IllegalArgumentException("salt must be >= 16 bytes");
            if (iv.length != IV_BYTES) throw new IllegalArgumentException("iv must be 12 bytes");
            if (ciphertext.length == 0 || ciphertext.length > MAX_PLAINTEXT_BYTES + 64)
                throw new IllegalArgumentException("ciphertext size out of range");
            if (baseRevision < 0) throw new IllegalArgumentException("baseRevision must be >= 0");
            if (deviceId == null || deviceId.isBlank() || deviceId.length() > 64)
                throw new IllegalArgumentException("deviceId must be 1..64 chars");
            salt = salt.clone();
            iv = iv.clone();
            ciphertext = ciphertext.clone();
        }
        @Override public byte[] salt() { return salt.clone(); }
        @Override public byte[] iv() { return iv.clone(); }
        @Override public byte[] ciphertext() { return ciphertext.clone(); }
        @Override public boolean equals(Object o) {
            return o instanceof Envelope other && version == other.version
                    && iterations == other.iterations && baseRevision == other.baseRevision
                    && createdAtEpochMilli == other.createdAtEpochMilli
                    && deviceId.equals(other.deviceId)
                    && Arrays.equals(salt, other.salt) && Arrays.equals(iv, other.iv)
                    && Arrays.equals(ciphertext, other.ciphertext);
        }
        @Override public int hashCode() {
            return Objects.hash(version, iterations, baseRevision, deviceId,
                    createdAtEpochMilli, Arrays.hashCode(salt),
                    Arrays.hashCode(iv), Arrays.hashCode(ciphertext));
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("version", (long) version);
            m.put("iterations", (long) iterations);
            m.put("saltBase64", Base64.getEncoder().encodeToString(salt));
            m.put("ivBase64", Base64.getEncoder().encodeToString(iv));
            m.put("ciphertextBase64", Base64.getEncoder().encodeToString(ciphertext));
            m.put("baseRevision", baseRevision);
            m.put("deviceId", deviceId);
            m.put("createdAtEpochMilli", createdAtEpochMilli);
            return JsonMini.stringify(m);
        }

        public static Envelope fromJson(String json) {
            Map<String, Object> m = JsonMini.parseObject(json);
            for (String k : m.keySet())
                if (!ENVELOPE_KEYS.contains(k))
                    throw new IllegalArgumentException("Unknown field in sync envelope: \"" + k + "\"");
            return new Envelope(
                    Math.toIntExact(requireLong(m, "version")),
                    Math.toIntExact(requireLong(m, "iterations")),
                    decode(requireString(m, "saltBase64"), "saltBase64"),
                    decode(requireString(m, "ivBase64"), "ivBase64"),
                    decode(requireString(m, "ciphertextBase64"), "ciphertextBase64"),
                    requireLong(m, "baseRevision"),
                    requireString(m, "deviceId"),
                    requireLong(m, "createdAtEpochMilli"));
        }

        private static String requireString(Map<String, Object> m, String key) {
            if (!(m.get(key) instanceof String s))
                throw new IllegalArgumentException("Field \"" + key + "\" must be a string");
            return s;
        }
        private static long requireLong(Map<String, Object> m, String key) {
            if (!(m.get(key) instanceof Long n))
                throw new IllegalArgumentException("Field \"" + key + "\" must be an integer");
            return n;
        }
        private static byte[] decode(String s, String field) {
            try {
                return Base64.getDecoder().decode(s);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Field \"" + field + "\" is not valid base64", e);
            }
        }
    }

    public static Envelope encrypt(byte[] plaintext, char[] passphrase,
                                   long baseRevision, String deviceId) {
        return encrypt(plaintext, passphrase, baseRevision, deviceId,
                DEFAULT_ITERATIONS, System.currentTimeMillis(), new SecureRandom());
    }

    static Envelope encrypt(byte[] plaintext, char[] passphrase, long baseRevision,
                            String deviceId, int iterations, long createdAt, SecureRandom random) {
        Objects.requireNonNull(plaintext, "plaintext");
        if (plaintext.length == 0 || plaintext.length > MAX_PLAINTEXT_BYTES)
            throw new IllegalArgumentException(
                    "plaintext must be 1.." + MAX_PLAINTEXT_BYTES + " bytes");
        requirePassphrase(passphrase);
        if (iterations < MIN_ITERATIONS)
            throw new IllegalArgumentException("iterations below minimum " + MIN_ITERATIONS);
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(salt);
        random.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt, iterations),
                    new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(ENVELOPE_VERSION, baseRevision, deviceId));
            byte[] ciphertext = cipher.doFinal(plaintext);
            return new Envelope(ENVELOPE_VERSION, iterations, salt, iv, ciphertext,
                    baseRevision, deviceId, createdAt);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public static byte[] decrypt(Envelope envelope, char[] passphrase) {
        Objects.requireNonNull(envelope, "envelope");
        requirePassphrase(passphrase);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    deriveKey(passphrase, envelope.salt(), envelope.iterations()),
                    new GCMParameterSpec(TAG_BITS, envelope.iv()));
            cipher.updateAAD(aad(envelope.version(), envelope.baseRevision(), envelope.deviceId()));
            return cipher.doFinal(envelope.ciphertext());
        } catch (AEADBadTagException e) {
            throw new DecryptionException(
                    "Wrong passphrase or tampered sync data; nothing was decrypted.", e);
        } catch (GeneralSecurityException e) {
            throw new DecryptionException("Decryption failed; nothing was decrypted.", e);
        }
    }

    private static byte[] aad(int version, long baseRevision, String deviceId) {
        return ("DreamPlaySync/v" + version + "|" + baseRevision + "|" + deviceId)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void requirePassphrase(char[] passphrase) {
        if (passphrase == null || passphrase.length < 8)
            throw new IllegalArgumentException("Sync passphrase must be at least 8 characters");
    }

    private static SecretKey deriveKey(char[] passphrase, byte[] salt, int iterations)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, KEY_BITS);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            return new SecretKeySpec(key, "AES");
        } finally {
            spec.clearPassword();
        }
    }

    // ---- Conflict surface (never silent) ----

    public enum SyncStatus { IN_SYNC, LOCAL_AHEAD, REMOTE_AHEAD, CONFLICT }

    /**
     * @param lastSyncedRevision revision both sides agreed on at last sync
     * @param localRevision current local revision
     * @param remoteRevision current remote (envelope base) revision
     */
    public record SyncState(long lastSyncedRevision, long localRevision, long remoteRevision) {
        public SyncState {
            if (lastSyncedRevision < 0 || localRevision < lastSyncedRevision
                    || remoteRevision < lastSyncedRevision)
                throw new IllegalArgumentException(
                        "Revisions must be >= lastSyncedRevision >= 0");
        }
    }

    /** Classification only. CONFLICT is surfaced; no winner is ever picked here. */
    public static SyncStatus assess(SyncState state) {
        Objects.requireNonNull(state, "state");
        boolean localChanged = state.localRevision() > state.lastSyncedRevision();
        boolean remoteChanged = state.remoteRevision() > state.lastSyncedRevision();
        if (localChanged && remoteChanged) return SyncStatus.CONFLICT;
        if (localChanged) return SyncStatus.LOCAL_AHEAD;
        if (remoteChanged) return SyncStatus.REMOTE_AHEAD;
        return SyncStatus.IN_SYNC;
    }

    public enum ResolutionChoice { KEEP_LOCAL, KEEP_REMOTE, KEEP_BOTH_MANUAL_MERGE }

    public record ResolutionPlan(ResolutionChoice choice, long newRevision,
                                 boolean uploadLocal, boolean downloadRemote,
                                 boolean keepRemoteCopyAside, String explanation) {}

    /**
     * Plan for an explicit user choice on a conflict. Refuses to plan a
     * "resolution" when there is no conflict, so this path can never be
     * used to silently overwrite a merely-ahead side.
     */
    public static ResolutionPlan resolutionPlan(SyncState state, ResolutionChoice choice) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(choice, "choice");
        if (assess(state) != SyncStatus.CONFLICT)
            throw new IllegalArgumentException(
                    "No sync conflict to resolve (status " + assess(state) + ")");
        long newRevision = Math.max(state.localRevision(), state.remoteRevision()) + 1;
        return switch (choice) {
            case KEEP_LOCAL -> new ResolutionPlan(choice, newRevision, true, false, true,
                    "Upload local as revision " + newRevision
                    + "; the remote version is kept aside, not deleted.");
            case KEEP_REMOTE -> new ResolutionPlan(choice, newRevision, false, true, true,
                    "Download remote; the local version is kept aside, not deleted.");
            case KEEP_BOTH_MANUAL_MERGE -> new ResolutionPlan(choice, newRevision,
                    false, false, true,
                    "Keep both versions side by side for manual merge; "
                    + "nothing is uploaded or overwritten until you finish.");
        };
    }
}
