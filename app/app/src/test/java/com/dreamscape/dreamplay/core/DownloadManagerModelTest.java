package com.dreamscape.dreamplay.core;
import java.util.List;
public final class DownloadManagerModelTest {
    static int passed = 0, failed = 0;
    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
    public static void main(String[] a) {
        var m = new DownloadManagerModel();
        long bigFree = 1L << 40;
        // queue priorities deterministic + dedupe
        long low = m.enqueue("https://x/low.bin", "h-low", 300, 100, List.of("c0","c1","c2"), DownloadManagerModel.Priority.LOW);
        long high = m.enqueue("https://x/high.bin", "h-high", 200, 100, List.of("a0","a1"), DownloadManagerModel.Priority.HIGH);
        long norm = m.enqueue("https://x/norm.bin", "h-norm", 100, 100, List.of("n0"), DownloadManagerModel.Priority.NORMAL);
        check("enqueue-ids", low > 0 && high > 0 && norm > 0);
        check("queue-priority-order", m.nextQueued() == high);
        check("dedupe-url+hash", m.enqueue("https://x/high.bin", "h-high", 200, 100, List.of("a0","a1"), DownloadManagerModel.Priority.LOW) == high && m.size() == 3);
        check("same-url-diff-hash-distinct", m.enqueue("https://x/high.bin", "h-other", 200, 100, List.of("a0","a1"), DownloadManagerModel.Priority.LOW) != high);
        check("invalid-chunk-count-refused", m.enqueue("https://x/bad.bin", "h-bad", 250, 100, List.of("only"), DownloadManagerModel.Priority.LOW) == -1);
        check("invalid-total-refused", m.enqueue("https://x/z.bin", "h-z", 0, 100, List.of(), DownloadManagerModel.Priority.LOW) == -1);

        // metered consent
        check("metered-no-consent-blocked", m.start(high, true, false, bigFree) == DownloadManagerModel.StartResult.NEEDS_METERED_CONSENT
            && m.state(high) == DownloadManagerModel.State.QUEUED);
        check("metered-consent-starts", m.start(high, true, true, bigFree) == DownloadManagerModel.StartResult.STARTED);
        // pause/resume offsets
        check("record-bytes", m.recordBytes(high, 150) && m.resumeOffset(high) == 150);
        check("pause-preserves-offset", m.pause(high) && m.resumeOffset(high) == 150);
        check("record-while-paused-refused", !m.recordBytes(high, 10) && m.resumeOffset(high) == 150);
        check("resume-unmetered-no-new-consent-needed", m.start(high, false, false, bigFree) == DownloadManagerModel.StartResult.STARTED);
        // PLANT offset beyond size
        check("PLANT-record-beyond-total-refused", !m.recordBytes(high, 51) && m.resumeOffset(high) == 150);
        check("PLANT-setResumeOffset-beyond-total-refused", !m.setResumeOffset(high, 201) && m.resumeOffset(high) == 150);
        check("record-to-exact-total", m.recordBytes(high, 50) && m.resumeOffset(high) == 200 && m.percent(high) == 100);
        // finish requires chunk verification
        check("finish-unverified-chunks-refused", !m.finish(high, "h-high", 200) && !m.canInstall(high));
        check("verify-chunks-ok", m.verifyChunk(high, 0, "a0") && m.verifyChunk(high, 1, "a1"));
        check("finish-and-install", m.finish(high, "h-high", 200) && m.canInstall(high) && m.install(high));

        // PLANT chunk hash mismatch resume
        check("start-low", m.start(low, false, false, bigFree) == DownloadManagerModel.StartResult.STARTED);
        m.recordBytes(low, 300);
        check("verify-chunk0-ok", m.verifyChunk(low, 0, "c0"));
        check("PLANT-chunk-mismatch-rewinds-to-chunk-start", !m.verifyChunk(low, 1, "WRONG")
            && m.resumeOffset(low) == 100 && m.state(low) == DownloadManagerModel.State.PAUSED);
        check("PLANT-chunk-mismatch-never-install", !m.install(low) && !m.canInstall(low));
        check("chunk-mismatch-redownload-path", m.start(low, false, false, bigFree) == DownloadManagerModel.StartResult.STARTED
            && m.recordBytes(low, 200) && m.verifyChunk(low, 1, "c1") && m.verifyChunk(low, 2, "c2")
            && m.finish(low, "h-low", 300) && m.install(low));

        // PLANT install partial + whole-hash quarantine
        m.start(norm, false, false, bigFree); m.recordBytes(norm, 50);
        check("PLANT-install-partial-refused", !m.install(norm));
        check("finish-partial-refused", !m.finish(norm, "h-norm", 100));
        m.recordBytes(norm, 50); m.verifyChunk(norm, 0, "n0");
        check("whole-hash-mismatch-quarantines", !m.finish(norm, "WRONG", 100)
            && m.state(norm) == DownloadManagerModel.State.QUARANTINED && !m.install(norm));
        check("quarantined-cannot-restart", m.start(norm, false, false, bigFree) == DownloadManagerModel.StartResult.WRONG_STATE);

        // unknown total
        var m2 = new DownloadManagerModel();
        long unk = m2.enqueue("https://x/stream.bin", "h-unk", DownloadManagerModel.UNKNOWN_TOTAL, 100, List.of(), DownloadManagerModel.Priority.NORMAL);
        check("unknown-total-percent-indeterminate", m2.percent(unk) == -1);
        check("unknown-total-start-chunk-precheck", m2.start(unk, false, false, bigFree) == DownloadManagerModel.StartResult.STARTED);
        m2.recordBytes(unk, 250);
        check("unknown-finish-total-mismatch-refused", !m2.finish(unk, "h-unk", 999));
        check("unknown-finish-ok", m2.finish(unk, "h-unk", 250) && m2.percent(unk) == 100 && m2.install(unk));

        // PLANT space overflow + precheck
        check("PLANT-space-overflow-fails-closed", !DownloadManagerModel.hasSpace(Long.MAX_VALUE, Long.MAX_VALUE - 10, 100));
        check("space-exact-fit", DownloadManagerModel.hasSpace(1100, 1000, 100));
        check("space-one-short", !DownloadManagerModel.hasSpace(1099, 1000, 100));
        check("space-negative-refused", !DownloadManagerModel.hasSpace(-1, 0, 0) && !DownloadManagerModel.hasSpace(100, -5, 0));
        var m3 = new DownloadManagerModel();
        long huge = m3.enqueue("https://x/huge.bin", "h-huge", Long.MAX_VALUE - 10, 100, List.of(), DownloadManagerModel.Priority.HIGH);
        check("PLANT-huge-download-space-refused", m3.start(huge, false, false, Long.MAX_VALUE) == DownloadManagerModel.StartResult.INSUFFICIENT_SPACE
            && m3.state(huge) == DownloadManagerModel.State.QUEUED);
        long small = m3.enqueue("https://x/small.bin", "h-small", 1000, 100, List.of(), DownloadManagerModel.Priority.LOW);
        check("space-precheck-insufficient", m3.start(small, false, false, 500) == DownloadManagerModel.StartResult.INSUFFICIENT_SPACE);

        // PLANT retry loop bounded + deterministic capped backoff
        check("backoff-deterministic", DownloadManagerModel.backoffMillis(1) == 1000
            && DownloadManagerModel.backoffMillis(2) == 2000 && DownloadManagerModel.backoffMillis(3) == 4000
            && DownloadManagerModel.backoffMillis(100) == 60000 && DownloadManagerModel.backoffMillis(100) == DownloadManagerModel.backoffMillis(100));
        var m4 = new DownloadManagerModel();
        long r = m4.enqueue("https://x/retry.bin", "h-r", 100, 100, List.of("r0"), DownloadManagerModel.Priority.NORMAL);
        long last = 0; int failures = 0;
        for (int i = 0; i < 20; i++) { long b = m4.recordFailure(r); if (b < 0) break; last = b; failures++; }
        check("PLANT-retry-loop-bounded", failures == DownloadManagerModel.MAX_ATTEMPTS - 1
            && m4.state(r) == DownloadManagerModel.State.FAILED && last == 8000);
        check("failed-cannot-start-or-install", m4.start(r, false, false, bigFree) == DownloadManagerModel.StartResult.WRONG_STATE && !m4.install(r));

        // Simple vs Pro
        check("simple-list", m.simpleList().size() == m.size() && m.simpleList().stream().anyMatch(s -> s.contains("high.bin") && s.contains("100%")));
        check("pro-detail", m.proDetail(high).contains("chunksVerified=2/2") && m.proDetail(high).contains("hash=h-high")
            && m2.proDetail(unk).contains("total=250"));
        check("unknown-id-safe", m.state(99999) == null && !m.install(99999) && m.percent(99999) == -1);

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
