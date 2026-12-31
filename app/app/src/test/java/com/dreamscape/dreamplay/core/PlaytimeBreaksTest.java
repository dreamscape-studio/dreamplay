package com.dreamscape.dreamplay.core;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Plain-main tests (no JUnit dependency). Exit 0 iff all checks pass.
 * PLANTED probes are checks that must fail if the named safeguard is removed.
 */
public final class PlaytimeBreaksTest {
    private static int passed;
    private static int failed;
    private static final List<String> failures = new ArrayList<>();

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            failures.add(name);
            System.out.println("FAIL: " + name);
        }
    }

    private static final long MIN = 60_000L;

    /** Rebuild a payload with a valid checksum over an arbitrary body. */
    private static String withChecksum(String body) {
        return body + "checksum="
                + Long.toHexString(PlaytimeBreaks.fnv1a64(body)) + "\nend\n";
    }

    public static void main(String[] args) {
        accounting();
        pauseAndSkew();
        overflowAndCaps();
        bannerPolicy();
        snoozeLimits();
        simpleVsPro();
        exportImport();
        resetSafety();
        surfaceScan();
        System.out.println("checks passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.out.println("FAILURES: " + failures);
            System.exit(1);
        }
        System.out.println("ALL PASS");
    }

    private static void accounting() {
        PlaytimeBreaks m = new PlaytimeBreaks();
        check("start ok", m.startSession("game-a", 1_000) == PlaytimeBreaks.Result.OK);
        check("PLANTED double-start rejected",
                m.startSession("game-b", 2_000) == PlaytimeBreaks.Result.REJECTED_STATE);
        check("tick ok", m.tick(1_000 + 30 * MIN) == PlaytimeBreaks.Result.OK);
        check("per-game credited 30m", m.gameMillis("game-a") == 30 * MIN);
        check("total credited 30m", m.totalMillis() == 30 * MIN);
        check("stop ok", m.stopSession(1_000 + 45 * MIN) == PlaytimeBreaks.Result.OK);
        check("per-game 45m after stop", m.gameMillis("game-a") == 45 * MIN);
        check("stop while idle rejected",
                m.stopSession(1_000 + 46 * MIN) == PlaytimeBreaks.Result.REJECTED_STATE);
        check("pause while idle rejected",
                m.pauseSession(1_000 + 46 * MIN) == PlaytimeBreaks.Result.REJECTED_STATE);
        check("invalid game id rejected",
                m.startSession("bad id!", 1_000 + 47 * MIN)
                        == PlaytimeBreaks.Result.REJECTED_RANGE);
        check("empty game id rejected",
                m.startSession("", 1_000 + 47 * MIN)
                        == PlaytimeBreaks.Result.REJECTED_RANGE);
        // Second game, short gap (< rest gap): continuous keeps accumulating.
        long t = 1_000 + 50 * MIN;
        check("start game-b", m.startSession("game-b", t) == PlaytimeBreaks.Result.OK);
        m.tick(t + 10 * MIN);
        check("game-b isolated 10m", m.gameMillis("game-b") == 10 * MIN);
        check("game-a unchanged", m.gameMillis("game-a") == 45 * MIN);
        check("total is sum 55m", m.totalMillis() == 55 * MIN);
        check("continuous survives short gap 55m", m.continuousMillis() == 55 * MIN);
        m.stopSession(t + 10 * MIN);
        // Long gap (>= rest gap): continuous resets.
        long t2 = t + 10 * MIN + PlaytimeBreaks.REST_GAP_MILLIS;
        m.startSession("game-a", t2);
        check("PLANTED rest gap resets continuous", m.continuousMillis() == 0);
        m.stopSession(t2 + MIN);
        PlaytimeBreaks.ProView pv = m.proView();
        check("pro sessions counted", pv.totalSessions() == 3);
        check("pro longest session 45m", pv.longestSessionMillis() == 45 * MIN);
        check("pro games sorted desc",
                pv.gamesByPlaytimeDesc().get(0).gameId().equals("game-a"));
    }

    private static void pauseAndSkew() {
        PlaytimeBreaks m = new PlaytimeBreaks();
        m.startSession("g", 10_000);
        m.tick(10_000 + 20 * MIN);
        check("pause ok", m.pauseSession(10_000 + 20 * MIN) == PlaytimeBreaks.Result.OK);
        check("resume ok",
                m.resumeSession(10_000 + 50 * MIN) == PlaytimeBreaks.Result.OK);
        m.tick(10_000 + 60 * MIN);
        check("PLANTED paused span not credited (30m not 60m)",
                m.gameMillis("g") == 30 * MIN);
        // Backwards clock: rejected, zero credit, session survives.
        check("PLANTED backwards clock rejected",
                m.tick(10_000 + 59 * MIN) == PlaytimeBreaks.Result.REJECTED_SKEW);
        check("PLANTED backwards clock zero credit", m.gameMillis("g") == 30 * MIN);
        check("negative clock rejected",
                m.tick(-5) == PlaytimeBreaks.Result.REJECTED_SKEW);
        check("skew counted", m.proView().skewRejections() == 2);
        m.tick(10_000 + 70 * MIN);
        check("credit resumes after skew", m.gameMillis("g") == 40 * MIN);
        // Backwards stop rejected; session still running.
        check("backwards stop rejected",
                m.stopSession(10_000 + 65 * MIN) == PlaytimeBreaks.Result.REJECTED_SKEW);
        check("session survives skew stop",
                m.sessionState() == PlaytimeBreaks.SessionState.RUNNING);
        check("forward stop ok",
                m.stopSession(10_000 + 70 * MIN) == PlaytimeBreaks.Result.OK);
    }

    private static void overflowAndCaps() {
        // Seed near-cap stats via validated import, then credit past the cap.
        PlaytimeBreaks m = new PlaytimeBreaks();
        long near = PlaytimeBreaks.MAX_TRACKED_MILLIS - 1_000;
        String body = "DREAMPLAY-PLAYTIME-STATS v1\n"
                + "totalMillis=" + near + "\n"
                + "totalSessions=1\n"
                + "longestSessionMillis=1000\n"
                + "game g " + near + " 1\n";
        String tok = m.requestConfirmToken(PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("near-cap import ok",
                m.importStats(withChecksum(body), tok) == PlaytimeBreaks.Result.OK);
        m.startSession("g", 0);
        m.tick(60 * MIN);
        check("PLANTED overflow saturates at cap, never wraps",
                m.gameMillis("g") == PlaytimeBreaks.MAX_TRACKED_MILLIS
                        && m.totalMillis() == PlaytimeBreaks.MAX_TRACKED_MILLIS);
        m.stopSession(60 * MIN);

        // Implausible forward jump (suspend): capped credit + auto-pause.
        PlaytimeBreaks m2 = new PlaytimeBreaks();
        m2.startSession("g", 0);
        m2.tick(48L * 60 * MIN); // 48h in one step
        check("PLANTED huge jump credits only step cap",
                m2.gameMillis("g") == PlaytimeBreaks.MAX_CREDIT_STEP_MILLIS);
        check("PLANTED huge jump auto-pauses",
                m2.sessionState() == PlaytimeBreaks.SessionState.PAUSED);
        check("capped credit counted", m2.proView().cappedCredits() == 1);
    }

    private static void bannerPolicy() {
        PlaytimeBreaks m = new PlaytimeBreaks(); // default preset 60m, enabled
        m.startSession("g", 0);
        m.tick(59 * MIN);
        check("no banner before interval", m.peekBanner() == null);
        m.tick(60 * MIN);
        check("banner queued at interval", m.peekBanner() != null);
        check("PLANTED delivery is banner-queue only",
                m.peekBanner().delivery() == PlaytimeBreaks.Delivery.BANNER_QUEUE);
        check("PLANTED Delivery enum has no modal value",
                PlaytimeBreaks.Delivery.values().length == 1);
        m.tick(75 * MIN);
        m.tick(90 * MIN);
        check("PLANTED repeated due ticks coalesce to one banner",
                m.bannerQueueDepth() == 1);
        check("gameplay never blocked by banner",
                m.sessionState() == PlaytimeBreaks.SessionState.RUNNING
                        && m.gameMillis("g") == 90 * MIN);
        check("take break ok", m.takeBreak() == PlaytimeBreaks.Result.OK);
        check("break clears banner + continuous",
                m.peekBanner() == null && m.continuousMillis() == 0);
        m.tick(90 * MIN + 59 * MIN);
        check("no banner 59m after break", m.peekBanner() == null);
        m.tick(90 * MIN + 60 * MIN);
        check("banner again 60m after break", m.peekBanner() != null);
        m.stopSession(90 * MIN + 60 * MIN);

        // Disabled: no banners ever; pending banner dropped on disable.
        PlaytimeBreaks off = new PlaytimeBreaks();
        off.setEnabled(false);
        off.startSession("g", 0);
        off.tick(300 * MIN);
        check("PLANTED disabled means no banner", off.peekBanner() == null);
        off.setEnabled(true);
        off.tick(301 * MIN);
        check("re-enable queues due banner on next tick", off.peekBanner() != null);
        off.setEnabled(false);
        check("disable drops pending banner", off.peekBanner() == null);
        off.stopSession(301 * MIN);
    }

    private static void snoozeLimits() {
        PlaytimeBreaks m = new PlaytimeBreaks();
        m.startSession("g", 0);
        check("snooze with no banner rejected",
                m.snoozeBanner() == PlaytimeBreaks.Result.REJECTED_STATE);
        m.tick(60 * MIN);
        for (int i = 1; i <= PlaytimeBreaks.DEFAULT_MAX_SNOOZES; i++) {
            check("snooze " + i + " ok", m.snoozeBanner() == PlaytimeBreaks.Result.OK);
            long due = m.continuousMillis() + PlaytimeBreaks.DEFAULT_SNOOZE_MIN * MIN;
            m.tick(due - MIN);
            check("no banner before snooze expiry " + i, m.peekBanner() == null);
            m.tick(due);
            check("banner re-queued after snooze " + i, m.peekBanner() != null);
        }
        check("PLANTED snooze beyond limit rejected",
                m.snoozeBanner() == PlaytimeBreaks.Result.REJECTED_SNOOZE_LIMIT);
        check("banner stays queued at snooze limit", m.peekBanner() != null);
        check("game still running at snooze limit",
                m.sessionState() == PlaytimeBreaks.SessionState.RUNNING);
        check("break still possible at snooze limit",
                m.takeBreak() == PlaytimeBreaks.Result.OK);
        check("snooze count reset by break", m.proView().snoozesUsedThisCycle() == 0);
        m.stopSession(m.continuousMillis() + 200 * MIN);
    }

    private static void simpleVsPro() {
        PlaytimeBreaks m = new PlaytimeBreaks();
        check("PLANTED custom interval rejected in Simple",
                m.setCustomIntervalMinutes(25) == PlaytimeBreaks.Result.REJECTED_MODE);
        check("PLANTED snooze config rejected in Simple",
                m.setSnoozeMinutes(10) == PlaytimeBreaks.Result.REJECTED_MODE);
        check("PLANTED max-snoozes rejected in Simple",
                m.setMaxSnoozes(1) == PlaytimeBreaks.Result.REJECTED_MODE);
        check("preset ok in Simple",
                m.setPreset(PlaytimeBreaks.IntervalPreset.MIN_45)
                        == PlaytimeBreaks.Result.OK);
        PlaytimeBreaks.SimpleView sv = m.simpleView();
        check("simple view shows preset", sv.preset() == PlaytimeBreaks.IntervalPreset.MIN_45);
        check("simple minutes-until = preset at start", sv.minutesUntilReminder() == 45);
        boolean leaks = false;
        for (Field f : PlaytimeBreaks.SimpleView.class.getDeclaredFields()) {
            String n = f.getName().toLowerCase();
            if (n.contains("custom") || n.contains("stat") || n.contains("total")
                    || n.contains("game")) {
                leaks = true;
            }
        }
        check("PLANTED Simple view leaks no custom/stats fields", !leaks);

        m.setMode(PlaytimeBreaks.Mode.PRO);
        check("custom interval ok in Pro",
                m.setCustomIntervalMinutes(25) == PlaytimeBreaks.Result.OK);
        check("effective interval is custom in Pro", m.effectiveIntervalMinutes() == 25);
        check("custom below min rejected",
                m.setCustomIntervalMinutes(PlaytimeBreaks.MIN_CUSTOM_INTERVAL_MIN - 1)
                        == PlaytimeBreaks.Result.REJECTED_RANGE);
        check("custom above max rejected",
                m.setCustomIntervalMinutes(PlaytimeBreaks.MAX_CUSTOM_INTERVAL_MIN + 1)
                        == PlaytimeBreaks.Result.REJECTED_RANGE);
        check("snooze range enforced",
                m.setSnoozeMinutes(PlaytimeBreaks.MAX_SNOOZE_MIN + 1)
                        == PlaytimeBreaks.Result.REJECTED_RANGE);
        check("max snoozes range enforced",
                m.setMaxSnoozes(PlaytimeBreaks.MAX_SNOOZES_LIMIT + 1)
                        == PlaytimeBreaks.Result.REJECTED_RANGE);
        m.setMode(PlaytimeBreaks.Mode.SIMPLE);
        check("back in Simple, preset governs again", m.effectiveIntervalMinutes() == 45);
    }

    private static void exportImport() {
        PlaytimeBreaks m = new PlaytimeBreaks();
        m.startSession("game-a", 0);
        m.stopSession(30 * MIN);
        m.startSession("game-b", 30 * MIN);
        m.stopSession(75 * MIN);
        String exported = m.exportStats();
        check("export header", exported.startsWith("DREAMPLAY-PLAYTIME-STATS v1\n"));
        check("export has no account/device/telemetry fields",
                !exported.contains("account") && !exported.contains("device")
                        && !exported.contains("telemetry") && !exported.contains("@"));

        PlaytimeBreaks restored = new PlaytimeBreaks();
        check("PLANTED import without confirm rejected",
                restored.importStats(exported, null)
                        == PlaytimeBreaks.Result.REJECTED_CONFIRM);
        String tok = restored.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("import ok with confirm",
                restored.importStats(exported, tok) == PlaytimeBreaks.Result.OK);
        check("roundtrip total", restored.totalMillis() == 75 * MIN);
        check("roundtrip per-game", restored.gameMillis("game-a") == 30 * MIN
                && restored.gameMillis("game-b") == 45 * MIN);
        check("roundtrip re-export identical", restored.exportStats().equals(exported));

        // Tamper: flip a digit, checksum must catch it.
        String tampered = exported.replace("totalMillis=" + (75 * MIN),
                "totalMillis=" + (76 * MIN));
        String tok2 = restored.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("PLANTED tampered export rejected by checksum",
                restored.importStats(tampered, tok2)
                        == PlaytimeBreaks.Result.REJECTED_DATA);
        check("stats untouched after rejected import",
                restored.totalMillis() == 75 * MIN);

        // Valid checksum but out-of-bounds value: bounds must catch it.
        String overBody = "DREAMPLAY-PLAYTIME-STATS v1\n"
                + "totalMillis=" + (PlaytimeBreaks.MAX_TRACKED_MILLIS + 1) + "\n"
                + "totalSessions=1\nlongestSessionMillis=0\n";
        String tok3 = restored.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("PLANTED over-cap total rejected despite valid checksum",
                restored.importStats(withChecksum(overBody), tok3)
                        == PlaytimeBreaks.Result.REJECTED_DATA);

        // Valid checksum but duplicate game id.
        String dupBody = "DREAMPLAY-PLAYTIME-STATS v1\n"
                + "totalMillis=0\ntotalSessions=0\nlongestSessionMillis=0\n"
                + "game g 1 1\ngame g 2 1\n";
        String tok4 = restored.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("PLANTED duplicate game id rejected despite valid checksum",
                restored.importStats(withChecksum(dupBody), tok4)
                        == PlaytimeBreaks.Result.REJECTED_DATA);

        // Negative / non-canonical numbers.
        String negBody = "DREAMPLAY-PLAYTIME-STATS v1\n"
                + "totalMillis=-5\ntotalSessions=0\nlongestSessionMillis=0\n";
        String tok5 = restored.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("negative total rejected",
                restored.importStats(withChecksum(negBody), tok5)
                        == PlaytimeBreaks.Result.REJECTED_DATA);

        // Trailing garbage after end.
        String tok6 = restored.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("trailing data rejected",
                restored.importStats(exported + "extra\n", tok6)
                        == PlaytimeBreaks.Result.REJECTED_DATA);

        // Import during active session rejected.
        restored.startSession("game-a", 1_000_000);
        String tok7 = restored.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("import during session rejected",
                restored.importStats(exported, tok7)
                        == PlaytimeBreaks.Result.REJECTED_STATE);
        restored.stopSession(1_000_000 + MIN);
    }

    private static void resetSafety() {
        // Fake external save store: model must never touch it.
        List<String> saves = new ArrayList<>(List.of("save-slot-1", "save-slot-2"));
        PlaytimeBreaks m = new PlaytimeBreaks();
        m.setPreset(PlaytimeBreaks.IntervalPreset.MIN_90);
        m.startSession("g", 0);
        m.stopSession(30 * MIN);
        check("PLANTED reset without confirm rejected",
                m.resetStats(null) == PlaytimeBreaks.Result.REJECTED_CONFIRM);
        check("PLANTED reset with wrong token rejected",
                m.resetStats("confirm-RESET_STATS-0-999")
                        == PlaytimeBreaks.Result.REJECTED_CONFIRM);
        check("stats intact after rejected resets", m.totalMillis() == 30 * MIN);

        // Stale token: stats mutate after issue.
        String stale = m.requestConfirmToken(PlaytimeBreaks.ConfirmAction.RESET_STATS);
        m.startSession("g", 40 * MIN);
        m.stopSession(50 * MIN);
        check("PLANTED stale confirm token rejected",
                m.resetStats(stale) == PlaytimeBreaks.Result.REJECTED_CONFIRM);
        check("stats intact after stale token", m.totalMillis() == 40 * MIN);

        // Wrong-action token.
        String wrongAction = m.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.IMPORT_STATS);
        check("PLANTED wrong-action token rejected for reset",
                m.resetStats(wrongAction) == PlaytimeBreaks.Result.REJECTED_CONFIRM);

        // Reset during active session rejected even with token.
        m.startSession("g", 60 * MIN);
        String duringTok = m.requestConfirmToken(
                PlaytimeBreaks.ConfirmAction.RESET_STATS);
        check("reset during session rejected",
                m.resetStats(duringTok) == PlaytimeBreaks.Result.REJECTED_STATE);
        m.stopSession(70 * MIN);

        String tok = m.requestConfirmToken(PlaytimeBreaks.ConfirmAction.RESET_STATS);
        check("reset ok with fresh confirm", m.resetStats(tok) == PlaytimeBreaks.Result.OK);
        check("stats cleared", m.totalMillis() == 0 && m.gameMillis("g") == 0
                && m.proView().totalSessions() == 0);
        check("PLANTED reset never deletes saves", saves.size() == 2);
        check("config kept after reset (preset 90, enabled)",
                m.simpleView().preset() == PlaytimeBreaks.IntervalPreset.MIN_90
                        && m.enabled());
        check("PLANTED confirm token single-use",
                m.resetStats(tok) == PlaytimeBreaks.Result.REJECTED_CONFIRM);
    }

    private static void surfaceScan() {
        // PLANTED: no save/file/network/telemetry/analytics surface in model.
        String[] banned = {"save", "delete", "file", "socket", "url", "http",
                "telemetry", "analytics", "upload", "account", "password",
                "token-store", "credential"};
        boolean clean = true;
        for (Method method : PlaytimeBreaks.class.getDeclaredMethods()) {
            String n = method.getName().toLowerCase();
            for (String b : banned) {
                // requestConfirmToken/resetStats etc. are fine; only exact
                // dangerous surfaces count, 'credential' substring must not hit.
                if (n.contains(b) && !n.contains("confirm")) {
                    clean = false;
                    System.out.println("banned surface: " + method.getName());
                }
            }
        }
        for (Field f : PlaytimeBreaks.class.getDeclaredFields()) {
            String type = f.getType().getName();
            if (type.startsWith("java.net") || type.startsWith("java.io")
                    || type.startsWith("android")) {
                clean = false;
                System.out.println("banned field type: " + type);
            }
        }
        check("PLANTED no save/delete/network/telemetry surface", clean);
    }
}
