package com.dreamscape.dreamplay.core;
import java.util.*;

/** Pure-Java download manager + resume model. No network, no files, no Android. */
public final class DownloadManagerModel {
    public enum State { QUEUED, RUNNING, PAUSED, COMPLETE, QUARANTINED, FAILED }
    public enum Priority { LOW(0), NORMAL(1), HIGH(2); final int rank; Priority(int r){rank=r;} }
    public enum StartResult { STARTED, NOT_FOUND, WRONG_STATE, NEEDS_METERED_CONSENT, INSUFFICIENT_SPACE, RETRY_EXHAUSTED }
    public static final long UNKNOWN_TOTAL = -1L;
    public static final int MAX_ATTEMPTS = 5;
    public static final long BACKOFF_BASE_MS = 1000L, BACKOFF_CAP_MS = 60000L;
    public static final long DEFAULT_RESERVE_BYTES = 16L * 1024 * 1024;

    static final class Dl {
        long id, seq, total, offset; String url, hash; int chunkSize; Priority prio;
        List<String> chunkHashes; boolean[] chunkVerified; State state = State.QUEUED;
        int attempts; boolean meteredConsent; String quarantineReason = "";
    }
    private final LinkedHashMap<Long, Dl> byId = new LinkedHashMap<>();
    private final HashMap<String, Long> dedupe = new HashMap<>();
    private long nextId = 1, nextSeq = 0;

    /** Returns existing id for duplicate url+hash; -1 on invalid input. Same url, different hash = distinct. */
    public long enqueue(String url, String expectedHash, long total, int chunkSize,
                        List<String> chunkHashes, Priority prio) {
        if (url == null || url.isBlank() || expectedHash == null || expectedHash.isBlank()
                || total < UNKNOWN_TOTAL || total == 0 || chunkSize <= 0 || prio == null) return -1;
        List<String> ch = chunkHashes == null ? List.of() : List.copyOf(chunkHashes);
        if (!ch.isEmpty() && total != UNKNOWN_TOTAL) {
            long want = total / chunkSize + (total % chunkSize == 0 ? 0 : 1); // overflow-safe ceil
            if (want != ch.size()) return -1;
        }
        if (ch.stream().anyMatch(h -> h == null || h.isBlank())) return -1;
        String key = url + "\0" + expectedHash;
        Long existing = dedupe.get(key);
        if (existing != null) return existing;
        Dl d = new Dl(); d.id = nextId++; d.seq = nextSeq++; d.url = url; d.hash = expectedHash;
        d.total = total; d.chunkSize = chunkSize; d.chunkHashes = ch; d.prio = prio;
        d.chunkVerified = new boolean[ch.size()];
        byId.put(d.id, d); dedupe.put(key, d.id);
        return d.id;
    }

    /** Deterministic: priority desc, then enqueue order asc. Only QUEUED. -1 if none. */
    public long nextQueued() {
        Dl best = null;
        for (Dl d : byId.values()) if (d.state == State.QUEUED
                && (best == null || d.prio.rank > best.prio.rank
                    || (d.prio.rank == best.prio.rank && d.seq < best.seq))) best = d;
        return best == null ? -1 : best.id;
    }

    /** Overflow-safe: need = remaining + reserve; if that overflows, no free value (<=Long.MAX) can satisfy it. */
    public static boolean hasSpace(long freeBytes, long remainingBytes, long reserveBytes) {
        if (freeBytes < 0 || remainingBytes < 0 || reserveBytes < 0) return false;
        long need;
        try { need = Math.addExact(remainingBytes, reserveBytes); }
        catch (ArithmeticException e) { return false; }
        return freeBytes >= need;
    }

    public StartResult start(long id, boolean metered, boolean consentGiven, long freeDiskBytes) {
        Dl d = byId.get(id); if (d == null) return StartResult.NOT_FOUND;
        if (d.state != State.QUEUED && d.state != State.PAUSED) return StartResult.WRONG_STATE;
        if (d.attempts >= MAX_ATTEMPTS) { d.state = State.FAILED; return StartResult.RETRY_EXHAUSTED; }
        if (metered && !consentGiven && !d.meteredConsent) return StartResult.NEEDS_METERED_CONSENT; // state unchanged
        if (consentGiven) d.meteredConsent = true;
        // Known total: precheck all remaining. Unknown: only honestly precheck one chunk + reserve.
        long remaining = d.total == UNKNOWN_TOTAL ? d.chunkSize : d.total - d.offset;
        if (!hasSpace(freeDiskBytes, remaining, DEFAULT_RESERVE_BYTES)) return StartResult.INSUFFICIENT_SPACE;
        d.state = State.RUNNING; return StartResult.STARTED;
    }

    public boolean pause(long id) {
        Dl d = byId.get(id);
        if (d == null || d.state != State.RUNNING) return false;
        d.state = State.PAUSED; return true; // offset preserved = resume point
    }

    /** Refuses (offset unchanged) on overflow or beyond known total. */
    public boolean recordBytes(long id, long n) {
        Dl d = byId.get(id);
        if (d == null || d.state != State.RUNNING || n <= 0) return false;
        long next; try { next = Math.addExact(d.offset, n); } catch (ArithmeticException e) { return false; }
        if (d.total != UNKNOWN_TOTAL && next > d.total) return false;
        d.offset = next; return true;
    }

    /** Explicit resume-offset restore (e.g. from persisted partial). Beyond known total: refused, unchanged. */
    public boolean setResumeOffset(long id, long offset) {
        Dl d = byId.get(id);
        if (d == null || offset < 0 || d.state == State.COMPLETE || d.state == State.QUARANTINED) return false;
        if (d.total != UNKNOWN_TOTAL && offset > d.total) return false;
        d.offset = offset;
        // Chunks at/after the new offset are no longer trusted as verified.
        for (int i = 0; i < d.chunkVerified.length; i++)
            if ((long) i * d.chunkSize >= offset) d.chunkVerified[i] = false;
        return true;
    }
    public long resumeOffset(long id) { Dl d = byId.get(id); return d == null ? -1 : d.offset; }

    /**
     * Verify one fully-downloaded chunk. Match: mark verified.
     * Mismatch: chunk quarantined, resume offset rewound to chunk start (bytes past a bad
     * chunk are never trusted), state PAUSED for re-download, install impossible until fixed.
     */
    public boolean verifyChunk(long id, int chunkIndex, String actualHash) {
        Dl d = byId.get(id);
        if (d == null || d.state == State.COMPLETE || d.state == State.QUARANTINED || d.state == State.FAILED || chunkIndex < 0 || chunkIndex >= d.chunkHashes.size() || actualHash == null) return false;
        long chunkStart = (long) chunkIndex * d.chunkSize;
        long chunkEnd = d.total == UNKNOWN_TOTAL ? chunkStart + d.chunkSize
                : Math.min(d.total, chunkStart + d.chunkSize);
        if (d.offset < chunkEnd) return false; // chunk not fully present yet
        if (d.chunkHashes.get(chunkIndex).equals(actualHash)) { d.chunkVerified[chunkIndex] = true; return true; }
        d.quarantineReason = "chunk " + chunkIndex + " hash mismatch";
        d.offset = chunkStart;
        for (int i = chunkIndex; i < d.chunkVerified.length; i++) d.chunkVerified[i] = false;
        if (d.state == State.RUNNING || d.state == State.QUEUED) d.state = State.PAUSED;
        return false;
    }

    /**
     * Finish + whole-file hash gate. Unknown total: finalTotal must equal offset (server said done).
     * Hash mismatch -> QUARANTINED (never install). Unverified chunks -> refused, not complete.
     */
    public boolean finish(long id, String actualWholeHash, long finalTotal) {
        Dl d = byId.get(id);
        if (d == null || actualWholeHash == null) return false;
        if (d.state != State.RUNNING && d.state != State.PAUSED) return false;
        if (d.total == UNKNOWN_TOTAL) {
            if (finalTotal != d.offset || finalTotal <= 0) return false;
        } else if (d.offset != d.total) return false; // partial: cannot finish
        for (boolean v : d.chunkVerified) if (!v) return false; // chunk verification incomplete
        if (!d.hash.equals(actualWholeHash)) {
            d.state = State.QUARANTINED; d.quarantineReason = "whole-file hash mismatch"; return false;
        }
        if (d.total == UNKNOWN_TOTAL) d.total = finalTotal;
        d.state = State.COMPLETE; return true;
    }

    public boolean canInstall(long id) { Dl d = byId.get(id); return d != null && d.state == State.COMPLETE; }
    /** Partial/paused/quarantined/failed/queued/running never install. */
    public boolean install(long id) { return canInstall(id); }

    /** Deterministic capped exponential backoff, no jitter: 1s,2s,4s,... cap 60s. attempt>=1. */
    public static long backoffMillis(int attempt) {
        if (attempt < 1) return BACKOFF_BASE_MS;
        int shift = Math.min(attempt - 1, 20); // bounded shift, no overflow
        return Math.min(BACKOFF_CAP_MS, BACKOFF_BASE_MS << shift);
    }
    /** Record a failed attempt. Bounded: after MAX_ATTEMPTS -> FAILED terminal, no retry loop. Returns backoff ms, or -1 if exhausted/wrong state. */
    public long recordFailure(long id) {
        Dl d = byId.get(id);
        if (d == null || d.state == State.COMPLETE || d.state == State.QUARANTINED || d.state == State.FAILED) return -1;
        d.attempts++;
        if (d.attempts >= MAX_ATTEMPTS) { d.state = State.FAILED; return -1; }
        d.state = State.QUEUED; return backoffMillis(d.attempts);
    }

    public int percent(long id) { // -1 = unknown total, show indeterminate, never fake a %
        Dl d = byId.get(id);
        if (d == null || d.total == UNKNOWN_TOTAL) return -1;
        return (int) Math.min(100, java.math.BigInteger.valueOf(d.offset).multiply(java.math.BigInteger.valueOf(100)).divide(java.math.BigInteger.valueOf(d.total)).longValue()); // overflow-safe
    }
    public State state(long id) { Dl d = byId.get(id); return d == null ? null : d.state; }
    public int size() { return byId.size(); }

    public List<String> simpleList() { // Simple: name-ish url tail, state, percent or '?'
        List<String> out = new ArrayList<>();
        for (Dl d : byId.values()) {
            int p = percent(d.id);
            out.add(d.url.substring(d.url.lastIndexOf('/') + 1) + " " + d.state + " " + (p < 0 ? "?" : p + "%"));
        }
        return out;
    }
    public String proDetail(long id) { // Pro: full audit detail
        Dl d = byId.get(id); if (d == null) return "not-found";
        int verified = 0; for (boolean v : d.chunkVerified) if (v) verified++;
        return "id=" + d.id + " url=" + d.url + " hash=" + d.hash + " state=" + d.state
            + " prio=" + d.prio + " offset=" + d.offset + " total=" + (d.total == UNKNOWN_TOTAL ? "unknown" : d.total)
            + " chunkSize=" + d.chunkSize + " chunksVerified=" + verified + "/" + d.chunkHashes.size()
            + " attempts=" + d.attempts + "/" + MAX_ATTEMPTS + " nextBackoffMs=" + backoffMillis(d.attempts + 1)
            + " meteredConsent=" + d.meteredConsent
            + (d.quarantineReason.isEmpty() ? "" : " quarantine=" + d.quarantineReason);
    }
}
