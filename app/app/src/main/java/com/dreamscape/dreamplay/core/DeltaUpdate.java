package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Technique 11: safe component updates with delta patches (zstd
 * --patch-from as first candidate, bsdiff/bspatch as the measured
 * alternative; exactly one survives the A74 comparison).
 *
 * <p>Three layers above the signed-manifest (TUF) layer, from the study:
 * A/B slots (never write over the live component), a mark-good health
 * gate after the first real successful launch, and a signed
 * anti-rollback floor (rollback to a known-good version above the floor
 * is allowed; downgrade below it is refused). A signature proves who
 * published, not that the new build works.
 *
 * <p>Delta rules: chunked application bounded by device RAM (zstd's
 * decode window can exceed the source; bspatch holds old+new), pre/post
 * SHA-256 for every chunk and the whole file, apply to temp + fsync +
 * atomic rename. The RAUC lesson is encoded: payloads over 2 GiB must
 * be chunk-manifested, never covered by one plain signature check that
 * could silently verify only part of the bytes.
 *
 * <p>Neither zstd nor bsdiff native code is vendored yet; bsdiff also
 * needs malformed-patch fuzzing first. Safe chunk size on A74: NOT TESTED.
 */
public final class DeltaUpdate {
    private DeltaUpdate() {}

    public enum Engine { ZSTD_PATCH_FROM, BSDIFF }

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    public static final long TWO_GIB = 2L * 1024 * 1024 * 1024;

    /** Chunk ceiling by RAM class; measured on A74 before any promise. */
    public static long chunkBytesFor(DeviceProfile device) {
        Objects.requireNonNull(device, "device");
        if (device.totalRamMb() <= 4096) return 16L * 1024 * 1024;
        if (device.totalRamMb() <= 6144) return 32L * 1024 * 1024;
        return 64L * 1024 * 1024;
    }

    public record Chunk(int index, long offset, long length,
                        String preSha256, String postSha256) {
        public Chunk {
            if (index < 0 || offset < 0 || length <= 0)
                throw new IllegalArgumentException("invalid chunk geometry");
            if (preSha256 == null || !SHA256.matcher(preSha256).matches()
                    || postSha256 == null || !SHA256.matcher(postSha256).matches())
                throw new IllegalArgumentException(
                        "every chunk needs pre/post SHA-256; a delta without hashes is a blind write");
        }
    }

    public record Plan(Engine engine, long oldSizeBytes, long newSizeBytes,
                       long chunkBytes, List<Chunk> chunks,
                       String wholePreSha256, String wholePostSha256,
                       List<String> applySteps) {
        public Plan {
            chunks = List.copyOf(chunks);
            applySteps = List.copyOf(applySteps);
        }
    }

    /**
     * Build a chunked delta plan. Chunk hashes are supplied by the
     * publisher manifest (verified against the signed manifest digest in
     * SupplyChain); this planner refuses unhashed, oversized, or
     * single-signature-over-2GiB plans.
     */
    public static Plan plan(DeviceProfile device, Engine engine,
                            long oldSizeBytes, long newSizeBytes,
                            List<String[]> chunkHashes,
                            String wholePreSha256, String wholePostSha256) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(chunkHashes, "chunkHashes");
        if (oldSizeBytes < 0 || newSizeBytes <= 0)
            throw new IllegalArgumentException("sizes must be old >= 0, new > 0");
        if (wholePreSha256 == null || !SHA256.matcher(wholePreSha256).matches()
                || wholePostSha256 == null || !SHA256.matcher(wholePostSha256).matches())
            throw new IllegalArgumentException("whole-file pre/post SHA-256 are mandatory");
        long chunkBytes = chunkBytesFor(device);
        long expectedChunks = (newSizeBytes + chunkBytes - 1) / chunkBytes;
        if (newSizeBytes > TWO_GIB && chunkHashes.size() <= 1)
            throw new IllegalArgumentException(
                    "payload over 2 GiB must use a chunked hash manifest; a single plain "
                            + "signature check is refused (RAUC CVE lesson)");
        if (chunkHashes.size() != expectedChunks)
            throw new IllegalArgumentException("manifest has " + chunkHashes.size()
                    + " chunks, expected " + expectedChunks + " for this device class");
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < chunkHashes.size(); i++) {
            String[] pair = chunkHashes.get(i);
            if (pair == null || pair.length != 2)
                throw new IllegalArgumentException("chunk " + i + " needs a pre/post hash pair");
            long offset = i * chunkBytes;
            long length = Math.min(chunkBytes, newSizeBytes - offset);
            chunks.add(new Chunk(i, offset, length, pair[0], pair[1]));
        }
        List<String> steps = List.of(
                "verify signed manifest digest before reading any patch byte",
                "verify whole-file pre SHA-256 of the installed component",
                "apply delta chunk by chunk into a temp file in the inactive A/B slot",
                "verify each chunk post SHA-256 as it is written",
                "fsync temp file, verify whole-file post SHA-256",
                "atomic rename into the inactive slot; live slot untouched",
                "first launch runs the health gate; only then mark-good",
                "on health failure, roll back to the previous slot automatically");
        return new Plan(engine, oldSizeBytes, newSizeBytes, chunkBytes, chunks,
                wholePreSha256, wholePostSha256, steps);
    }

    /** A/B slot state with mark-good and anti-rollback floor. */
    public static final class Slots {
        private String activeVersion;
        private String previousVersion;
        private String pendingVersion;
        private final String antiRollbackFloor;

        public Slots(String activeVersion, String antiRollbackFloor) {
            this.activeVersion = requireVersion(activeVersion);
            this.antiRollbackFloor = requireVersion(antiRollbackFloor);
            if (compareVersions(activeVersion, antiRollbackFloor) < 0)
                throw new IllegalArgumentException("active version is below the anti-rollback floor");
        }

        private static String requireVersion(String v) {
            if (v == null || !v.matches("[0-9]+(\\.[0-9]+){0,3}([-+][0-9A-Za-z.-]+)?"))
                throw new IllegalArgumentException("Invalid version: " + v);
            return v;
        }

        public String activeVersion() { return activeVersion; }
        public String previousVersion() { return previousVersion; }
        public String pendingVersion() { return pendingVersion; }

        /** Stage an update into the inactive slot; refuses downgrades below the floor. */
        public void stage(String newVersion) {
            requireVersion(newVersion);
            if (compareVersions(newVersion, antiRollbackFloor) < 0)
                throw new IllegalArgumentException("version " + newVersion
                        + " is below the signed anti-rollback floor " + antiRollbackFloor);
            if (compareVersions(newVersion, activeVersion) <= 0)
                throw new IllegalArgumentException(
                        "updates must move forward; downgrade happens only via rollback");
            pendingVersion = newVersion;
        }

        /** Health gate passed after first real launch: pending becomes active. */
        public void markGood() {
            if (pendingVersion == null)
                throw new IllegalStateException("no pending update to mark good");
            previousVersion = activeVersion;
            activeVersion = pendingVersion;
            pendingVersion = null;
        }

        /** Health gate failed: pending is discarded, active untouched. */
        public void markBad() {
            if (pendingVersion == null)
                throw new IllegalStateException("no pending update to discard");
            pendingVersion = null;
        }

        /** Intentional rollback to the previous slot, still above the floor. */
        public String rollback() {
            if (previousVersion == null)
                throw new IllegalStateException("no previous version kept for rollback");
            if (compareVersions(previousVersion, antiRollbackFloor) < 0)
                throw new IllegalStateException("previous version is below the anti-rollback floor");
            String from = activeVersion;
            activeVersion = previousVersion;
            previousVersion = from;
            return activeVersion;
        }
    }

    /** Numeric dotted-version comparison; suffixes compare after the numeric part. */
    public static int compareVersions(String a, String b) {
        String[] pa = a.split("[-+]", 2);
        String[] pb = b.split("[-+]", 2);
        String[] na = pa[0].split("\\.");
        String[] nb = pb[0].split("\\.");
        for (int i = 0; i < Math.max(na.length, nb.length); i++) {
            int va = i < na.length ? Integer.parseInt(na[i]) : 0;
            int vb = i < nb.length ? Integer.parseInt(nb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        String sa = pa.length > 1 ? pa[1] : "";
        String sb = pb.length > 1 ? pb[1] : "";
        return sa.compareTo(sb);
    }

    /** Engine choice must come from measurement, not preference. */
    public record Measurement(Engine engine, long patchBytes, long applyMillis,
                              long peakMemoryBytes, boolean fuzzed) {}

    public static Engine chooseEngine(Measurement zstd, Measurement bsdiff,
                                      DeviceProfile device) {
        Objects.requireNonNull(zstd, "zstd measurement");
        Objects.requireNonNull(bsdiff, "bsdiff measurement");
        Objects.requireNonNull(device, "device");
        long memoryBudget = device.totalRamMb() * 1024L * 1024L / 4;
        boolean zstdOk = zstd.peakMemoryBytes() <= memoryBudget;
        boolean bsdiffOk = bsdiff.peakMemoryBytes() <= memoryBudget && bsdiff.fuzzed();
        if (!zstdOk && !bsdiffOk)
            throw new IllegalStateException(
                    "neither delta engine fits the memory budget / fuzz gate on this device");
        if (zstdOk && !bsdiffOk) return Engine.ZSTD_PATCH_FROM;
        if (bsdiffOk && !zstdOk) return Engine.BSDIFF;
        // Both fit: smaller patch wins, zstd breaks ties (maintained, BSD-3 chosen).
        return bsdiff.patchBytes() < zstd.patchBytes() ? Engine.BSDIFF : Engine.ZSTD_PATCH_FROM;
    }
}
