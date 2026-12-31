package com.dreamscape.dreamplay.stream;

import com.dreamscape.dreamplay.core.EncryptedSync;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;

/**
 * Encrypted sync engine over a dumb transport (the user's own storage).
 * The transport only ever sees an {@link EncryptedSync} envelope JSON —
 * AES-256-GCM ciphertext, never plaintext, never the passphrase.
 *
 * <p>Conflict rule: if both sides changed since the last agreed revision
 * (by revision <em>and</em> by content hash, so same-revision divergence
 * is caught too), {@link #sync()} reports {@link Outcome#CONFLICT} and
 * changes nothing on either side. Resolution happens only through an
 * explicit {@link #resolve(EncryptedSync.ResolutionChoice)}; the losing
 * version is kept aside, never deleted. Stale/replayed envelopes (older
 * revision than last synced) are rejected. Decryption failure is
 * fail-closed: local data and the transport are left untouched.
 *
 * <p>No account, no server, no network code here: {@link Transport} is
 * supplied by the app layer (a file, the user's own storage, …).
 */
public final class SyncEngine {

    /** Ciphertext-only storage. Implementations must not need plaintext. */
    public interface Transport {
        Optional<String> fetchEnvelopeJson();
        void storeEnvelopeJson(String envelopeJson);
    }

    public enum Outcome {
        PUSHED, PULLED, IN_SYNC, CONVERGED, CONFLICT, STALE_REJECTED
    }

    /** Decryption/transport failure; nothing was changed. */
    public static final class SyncException extends RuntimeException {
        public SyncException(String message, Throwable cause) { super(message, cause); }
    }

    private final String deviceId;
    private final Transport transport;
    private byte[] localData;
    private long localRevision;
    private long lastSyncedRevision;
    private String lastSyncedHash;

    // Pending conflict (set by sync(), consumed by resolve()).
    private byte[] pendingRemoteData;
    private long pendingRemoteRevision;

    // Losing version kept aside by the last resolution / keep-both copy.
    private byte[] keptAsideData;
    private String keptAsideLabel;

    public SyncEngine(String deviceId, Transport transport, byte[] initialData,
                      long localRevision, long lastSyncedRevision, String lastSyncedHash) {
        if (deviceId == null || deviceId.isBlank() || deviceId.length() > 64)
            throw new IllegalArgumentException("deviceId must be 1..64 chars");
        this.deviceId = deviceId;
        this.transport = Objects.requireNonNull(transport, "transport");
        this.localData = requireData(initialData);
        if (localRevision < 0 || lastSyncedRevision < 0
                || lastSyncedRevision > localRevision)
            throw new IllegalArgumentException(
                    "Require localRevision >= lastSyncedRevision >= 0");
        this.localRevision = localRevision;
        this.lastSyncedRevision = lastSyncedRevision;
        this.lastSyncedHash = Objects.requireNonNull(lastSyncedHash, "lastSyncedHash");
    }

    /** Fresh device: revision 1, nothing synced yet. */
    public SyncEngine(String deviceId, Transport transport, byte[] initialData) {
        this(deviceId, transport, initialData, 1L, 0L, sha256Hex(new byte[0]));
    }

    public synchronized byte[] localData() { return localData.clone(); }
    public synchronized long localRevision() { return localRevision; }
    public synchronized long lastSyncedRevision() { return lastSyncedRevision; }
    public synchronized boolean hasPendingConflict() { return pendingRemoteData != null; }
    public synchronized Optional<byte[]> keptAsideData() {
        return keptAsideData == null ? Optional.empty()
                : Optional.of(keptAsideData.clone());
    }
    public synchronized String keptAsideLabel() { return keptAsideLabel; }

    /** Records a local edit. Identical content does not bump the revision. */
    public synchronized long localEdit(byte[] newData) {
        byte[] data = requireData(newData);
        if (!Arrays.equals(data, localData)) {
            localData = data;
            localRevision++;
        }
        return localRevision;
    }

    /**
     * One sync pass. Pushes, pulls, converges identical edits, or surfaces
     * a conflict — never silently overwrites either side.
     */
    public synchronized Outcome sync(char[] passphrase) {
        Objects.requireNonNull(passphrase, "passphrase");
        Optional<String> remoteJson = transport.fetchEnvelopeJson();
        if (remoteJson.isEmpty()) {
            if (localRevision == 0) localRevision = 1; // never publish revision 0
            push(passphrase, localRevision);
            markSynced(localRevision, sha256Hex(localData));
            return Outcome.PUSHED;
        }
        EncryptedSync.Envelope envelope;
        byte[] remoteData;
        try {
            envelope = EncryptedSync.Envelope.fromJson(remoteJson.get());
            remoteData = EncryptedSync.decrypt(envelope, passphrase);
        } catch (RuntimeException e) {
            throw new SyncException(
                    "Remote sync data could not be decrypted/parsed; "
                    + "nothing was changed.", e);
        }
        long remoteRevision = envelope.baseRevision();
        String remoteHash = sha256Hex(remoteData);
        String localHash = sha256Hex(localData);

        if (remoteRevision < lastSyncedRevision)
            return Outcome.STALE_REJECTED;

        // A legitimate remote change always carries a higher revision.
        // Same revision with different content is divergence/tampering:
        // surface it as a conflict, never pull it as an update.
        if (remoteRevision == lastSyncedRevision
                && !remoteHash.equals(lastSyncedHash)) {
            if (remoteHash.equals(localHash)) {
                markSynced(lastSyncedRevision, remoteHash);
                return Outcome.CONVERGED;
            }
            pendingRemoteData = remoteData;
            pendingRemoteRevision = remoteRevision;
            return Outcome.CONFLICT;
        }

        boolean localChanged = localRevision > lastSyncedRevision
                || !localHash.equals(lastSyncedHash);
        boolean remoteChanged = remoteRevision > lastSyncedRevision
                || !remoteHash.equals(lastSyncedHash);

        if (!localChanged && !remoteChanged) return Outcome.IN_SYNC;

        if (localChanged && remoteChanged) {
            if (localHash.equals(remoteHash)) {
                // Both sides made the identical edit: converge, no overwrite.
                long agreed = Math.max(localRevision, remoteRevision);
                localRevision = agreed;
                markSynced(agreed, localHash);
                return Outcome.CONVERGED;
            }
            pendingRemoteData = remoteData;
            pendingRemoteRevision = remoteRevision;
            return Outcome.CONFLICT;
        }
        if (localChanged) {
            push(passphrase, localRevision);
            markSynced(localRevision, localHash);
            return Outcome.PUSHED;
        }
        // Only remote changed: pull.
        localData = remoteData;
        localRevision = remoteRevision;
        markSynced(remoteRevision, remoteHash);
        return Outcome.PULLED;
    }

    /**
     * Explicit resolution of a pending conflict. Refuses when there is no
     * pending conflict, so this path can never overwrite a merely-ahead
     * side. The losing version is kept aside (see {@link #keptAsideData()}).
     */
    public synchronized Outcome resolve(EncryptedSync.ResolutionChoice choice,
                                        char[] passphrase) {
        Objects.requireNonNull(choice, "choice");
        Objects.requireNonNull(passphrase, "passphrase");
        if (pendingRemoteData == null)
            throw new IllegalStateException("No sync conflict to resolve.");
        long newRevision = Math.max(localRevision, pendingRemoteRevision) + 1;
        switch (choice) {
            case KEEP_LOCAL -> {
                keptAsideData = pendingRemoteData;
                keptAsideLabel = "remote@" + pendingRemoteRevision;
                localRevision = newRevision;
                push(passphrase, newRevision);
                markSynced(newRevision, sha256Hex(localData));
                clearPending();
                return Outcome.PUSHED;
            }
            case KEEP_REMOTE -> {
                keptAsideData = localData;
                keptAsideLabel = "local@" + localRevision;
                localData = pendingRemoteData;
                localRevision = newRevision;
                // Re-publish the adopted content at the new revision so the
                // other side sees the resolution instead of re-conflicting.
                push(passphrase, newRevision);
                markSynced(newRevision, sha256Hex(localData));
                clearPending();
                return Outcome.PULLED;
            }
            case KEEP_BOTH_MANUAL_MERGE -> {
                keptAsideData = pendingRemoteData;
                keptAsideLabel = "remote@" + pendingRemoteRevision + "-manual-merge";
                clearPending();
                // Nothing uploaded or overwritten; after a manual merge edit
                // the next sync surfaces the conflict again for KEEP_LOCAL.
                return Outcome.CONFLICT;
            }
        }
        throw new IllegalStateException("Unhandled choice " + choice);
    }

    private void push(char[] passphrase, long revision) {
        EncryptedSync.Envelope envelope =
                EncryptedSync.encrypt(localData, passphrase, revision, deviceId);
        transport.storeEnvelopeJson(envelope.toJson());
    }

    private void markSynced(long revision, String hash) {
        lastSyncedRevision = revision;
        lastSyncedHash = hash;
    }

    private void clearPending() {
        pendingRemoteData = null;
        pendingRemoteRevision = 0L;
    }

    private static byte[] requireData(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length == 0 || data.length > EncryptedSync.MAX_PLAINTEXT_BYTES)
            throw new IllegalArgumentException(
                    "data must be 1.." + EncryptedSync.MAX_PLAINTEXT_BYTES + " bytes");
        return data.clone();
    }

    public static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
