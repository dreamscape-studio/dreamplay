package com.dreamscape.dreamplay.core;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Technique 8: one-shot encrypted save transfer with LocalSend (LAN) and
 * croc (code-based, relay-capable). Neither replaces continuous encrypted
 * sync (Syncthing + age, already decided); they are the simple
 * transfer/recovery paths.
 *
 * <p>Enforced here: LocalSend encryption can never be off and the peer
 * fingerprint must be pinned at first pairing (self-signed certs make
 * first-contact trust the whole game); croc codes must carry enough
 * entropy and the public-relay metadata warning is explicit; received
 * files are hash-verified and path-checked before they touch a save dir.
 * Neither upstream binary is vendored yet; A74 performance NOT TESTED.
 */
public final class SaveTransfer {
    private SaveTransfer() {}

    public enum Method { LOCALSEND_LAN, CROC_CODE }

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern FINGERPRINT = Pattern.compile("[0-9a-f]{64}");

    public record LocalSendPeer(String deviceName, String fingerprintSha256,
                                boolean pinnedAtFirstPairing, boolean encryptionOn) {
        public LocalSendPeer {
            if (deviceName == null || deviceName.isBlank())
                throw new IllegalArgumentException("peer device name required");
            if (fingerprintSha256 == null
                    || !FINGERPRINT.matcher(fingerprintSha256.toLowerCase(Locale.ROOT)).matches())
                throw new IllegalArgumentException("peer fingerprint must be SHA-256 hex");
            fingerprintSha256 = fingerprintSha256.toLowerCase(Locale.ROOT);
            if (!encryptionOn)
                throw new IllegalArgumentException(
                        "LocalSend encryption cannot be turned off in DreamPlay");
        }
    }

    /**
     * Accept a LocalSend peer only if its fingerprint matches the pinned
     * one. A changed fingerprint is a possible LAN impersonator: refuse
     * and make the user re-pair explicitly.
     */
    public static String localSendPeerRejection(LocalSendPeer peer, String pinnedFingerprint) {
        Objects.requireNonNull(peer, "peer");
        if (pinnedFingerprint == null || pinnedFingerprint.isBlank())
            return peer.pinnedAtFirstPairing() ? null
                    : "first pairing must pin the peer fingerprint shown on both devices";
        if (!peer.fingerprintSha256().equals(pinnedFingerprint.toLowerCase(Locale.ROOT)))
            return "peer fingerprint changed since pairing; possible impersonator on this "
                    + "network. Re-pair explicitly if you replaced the device.";
        return null;
    }

    /**
     * croc code strength: the code is the transfer secret (PAKE). Short
     * human codes are refused; DreamPlay generates long ones.
     */
    public static String crocCodeRejection(String code) {
        if (code == null || code.isBlank()) return "transfer code is empty";
        String c = code.trim();
        if (c.length() < 12)
            return "transfer code too short; use the generated code (12+ characters)";
        long classes = c.chars().map(ch -> Character.isDigit(ch) ? 1
                : Character.isLowerCase(ch) ? 2 : Character.isUpperCase(ch) ? 3 : 4)
                .distinct().count();
        if (classes < 2)
            return "transfer code too predictable; use the generated code";
        return null;
    }

    /** Honest relay warning shown before a croc transfer starts. */
    public static String crocRelayWarning(boolean selfHostedRelay) {
        return selfHostedRelay
                ? "Using your own relay: content stays end-to-end encrypted."
                : "The public relay cannot read your files (end-to-end encrypted) but sees "
                        + "connection metadata. Prefer LocalSend on the same network, or a "
                        + "relay you host, for sensitive saves.";
    }

    public record ManifestEntry(String relativePath, long sizeBytes, String sha256) {
        public ManifestEntry {
            validateRelativePath(relativePath);
            if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be >= 0");
            if (sha256 == null || !SHA256.matcher(sha256).matches())
                throw new IllegalArgumentException("manifest entry needs a SHA-256 digest");
        }
    }

    /** Received paths must stay inside the save directory. */
    public static String validateRelativePath(String path) {
        if (path == null || path.isBlank())
            throw new IllegalArgumentException("relative path required");
        String p = path.replace('\\', '/');
        if (p.startsWith("/") || p.matches("(?i)[a-z]:/.*") || p.contains("\0"))
            throw new IllegalArgumentException("absolute paths are refused in transfers: " + path);
        for (String segment : p.split("/"))
            if (segment.equals("..") || segment.equals("."))
                throw new IllegalArgumentException("path traversal refused in transfer: " + path);
        return p;
    }

    /**
     * Verify a received manifest against actual digests before applying.
     * Returns the first mismatch description, or null when all match.
     */
    public static String verifyManifest(List<ManifestEntry> manifest,
                                        java.util.Map<String, String> actualSha256ByPath) {
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(actualSha256ByPath, "actualSha256ByPath");
        for (ManifestEntry e : manifest) {
            String actual = actualSha256ByPath.get(e.relativePath());
            if (actual == null) return "missing received file: " + e.relativePath();
            if (!actual.equals(e.sha256()))
                return "hash mismatch for " + e.relativePath()
                        + "; transfer is corrupt or tampered, nothing was applied";
        }
        return null;
    }

    /** Transfer is one-shot; it never silently becomes continuous sync. */
    public static String scopeNote(Method method) {
        return switch (method) {
            case LOCALSEND_LAN -> "LocalSend moves saves on your local network only, "
                    + "with no account and no internet. It is a transfer, not sync.";
            case CROC_CODE -> "croc moves saves once with a code, resumable, end-to-end "
                    + "encrypted. It is a transfer, not sync.";
        };
    }
}
