package com.dreamscape.dreamplay.core;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * DreamPlay session playtime accounting + break-reminder policy model.
 * Staging JVM only: pure Java, no Android APIs, no network, no telemetry,
 * no credentials, no file I/O. All state is local and caller-owned; the
 * caller supplies a monotonic millisecond clock (e.g. derived from
 * System.nanoTime in real wiring) and persists exportStats() output itself.
 *
 * Safety shape:
 *  - Reminders are banner-queue only. There is no modal delivery type in
 *    this model, so interrupting gameplay with a modal is unrepresentable.
 *  - Playtime credit is saturating with hard caps; counters never wrap.
 *  - Backwards clock movement is rejected with zero credit; an implausibly
 *    large forward jump credits only a capped amount and auto-pauses
 *    (device suspend is presumed, not marathon play).
 *  - Reset/import of stats requires a single-use confirm token bound to
 *    the action and the current stats version. This model holds no save
 *    data and has no save/delete surface, so reset cannot delete saves.
 */
public final class PlaytimeBreaks {

    // ---- bounds -----------------------------------------------------------
    /** Per-game and total tracked playtime cap: 10,000,000 hours. */
    public static final long MAX_TRACKED_MILLIS = 36_000_000_000_000L;
    /** Continuous-play counter cap: 7 days. */
    public static final long MAX_CONTINUOUS_MILLIS = 7L * 24 * 60 * 60 * 1000;
    /** Max credit from a single clock step: 12 hours; excess = suspend/skew. */
    public static final long MAX_CREDIT_STEP_MILLIS = 12L * 60 * 60 * 1000;
    public static final int MAX_GAMES = 4096;
    public static final int MAX_BANNER_QUEUE = 3;
    /** Gap between sessions at/above which the player counts as rested. */
    public static final long REST_GAP_MILLIS = 10L * 60 * 1000;

    public static final int MIN_CUSTOM_INTERVAL_MIN = 5;
    public static final int MAX_CUSTOM_INTERVAL_MIN = 480;
    public static final int MIN_SNOOZE_MIN = 1;
    public static final int MAX_SNOOZE_MIN = 30;
    public static final int DEFAULT_SNOOZE_MIN = 5;
    public static final int DEFAULT_MAX_SNOOZES = 3;
    public static final int MAX_SNOOZES_LIMIT = 5;

    public enum Mode { SIMPLE, PRO }

    /** Simple-mode interval presets (minutes). */
    public enum IntervalPreset {
        MIN_30(30), MIN_45(45), MIN_60(60), MIN_90(90), MIN_120(120);
        public final int minutes;
        IntervalPreset(int minutes) { this.minutes = minutes; }
    }

    /** The ONLY reminder surface. No modal value exists by construction. */
    public enum Delivery { BANNER_QUEUE }

    public enum Result {
        OK,
        REJECTED_STATE,      // e.g. pause while idle, start while active
        REJECTED_SKEW,       // backwards / negative clock: zero credit
        REJECTED_RANGE,      // config value outside allowed bounds
        REJECTED_MODE,       // Pro-only setting attempted in Simple mode
        REJECTED_LIMIT,      // game-count cap reached
        REJECTED_CONFIRM,    // missing/wrong/stale/reused confirm token
        REJECTED_SNOOZE_LIMIT,
        REJECTED_DATA        // export/import payload failed validation
    }

    public enum ConfirmAction { RESET_STATS, IMPORT_STATS }

    public enum SessionState { IDLE, RUNNING, PAUSED }

    /** A queued, non-interrupting break reminder banner. */
    public record Banner(long sequence, long queuedAtContinuousMillis,
                         String messageKey, Delivery delivery) {}

    /** Simple view: on/off + preset + coarse next-reminder only. No stats. */
    public record SimpleView(boolean enabled, IntervalPreset preset,
                             long minutesUntilReminder, boolean bannerPending) {}

    public record GameStat(String gameId, long playtimeMillis, long sessions) {}

    /** Pro view: full local stats. */
    public record ProView(boolean enabled, int effectiveIntervalMinutes,
                          Integer customIntervalMinutes, int snoozeMinutes,
                          int maxSnoozes, int snoozesUsedThisCycle,
                          long totalMillis, long totalSessions,
                          long longestSessionMillis, long continuousMillis,
                          long skewRejections, long cappedCredits,
                          List<GameStat> gamesByPlaytimeDesc) {}

    private static final class GameEntry {
        long playtimeMillis;
        long sessions;
    }

    // ---- config -----------------------------------------------------------
    private Mode mode = Mode.SIMPLE;
    private boolean enabled = true;
    private IntervalPreset preset = IntervalPreset.MIN_60;
    private Integer customIntervalMinutes = null; // Pro only
    private int snoozeMinutes = DEFAULT_SNOOZE_MIN;
    private int maxSnoozes = DEFAULT_MAX_SNOOZES;

    // ---- stats (resettable; config above is NOT touched by reset) ---------
    private final Map<String, GameEntry> games = new LinkedHashMap<>();
    private long totalMillis;
    private long totalSessions;
    private long longestSessionMillis;
    private long continuousMillis;        // play since last break/rest
    private long cycleBaseContinuous;     // continuous value at cycle start
    private long nextDueContinuous;       // continuous value when banner due
    private int snoozesUsed;
    private long skewRejections;
    private long cappedCredits;
    private final Deque<Banner> bannerQueue = new ArrayDeque<>();
    private long bannerSequence;

    // ---- session ----------------------------------------------------------
    private SessionState state = SessionState.IDLE;
    private String activeGameId;
    private long sessionMillis;
    private long lastSeenMillis = -1;     // last accepted monotonic reading
    private long lastStopMillis = -1;

    // ---- confirm tokens ---------------------------------------------------
    private long statsVersion;            // bumps on every stats mutation
    private long confirmNonce;
    private String pendingToken;
    private ConfirmAction pendingAction;
    private long pendingVersion = -1;

    public PlaytimeBreaks() {
        nextDueContinuous = effectiveIntervalMillis();
    }

    // ---- helpers ----------------------------------------------------------
    private static long saturatingAdd(long a, long b, long cap) {
        if (a >= cap) return cap;
        long r = a + b;
        if (r < 0 || r > cap) return cap;
        return r;
    }

    static boolean validGameId(String id) {
        if (id == null || id.isEmpty() || id.length() > 64) return false;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    public int effectiveIntervalMinutes() {
        if (mode == Mode.PRO && customIntervalMinutes != null) {
            return customIntervalMinutes;
        }
        return preset.minutes;
    }

    private long effectiveIntervalMillis() {
        return effectiveIntervalMinutes() * 60_000L;
    }

    private void recomputeDue() {
        nextDueContinuous = saturatingAdd(cycleBaseContinuous,
                effectiveIntervalMillis(), MAX_CONTINUOUS_MILLIS);
    }

    /** Returns false if the reading is skew (negative or backwards). */
    private boolean acceptClock(long nowMillis) {
        if (nowMillis < 0 || (lastSeenMillis >= 0 && nowMillis < lastSeenMillis)) {
            skewRejections++;
            statsVersion++;
            return false;
        }
        return true;
    }

    /**
     * Credit elapsed running time up to nowMillis. Caller has already
     * accepted the clock. A step larger than MAX_CREDIT_STEP_MILLIS credits
     * only the cap and auto-pauses (suspend presumed); returns true if the
     * session was auto-paused.
     */
    private boolean creditTo(long nowMillis) {
        if (state != SessionState.RUNNING) {
            lastSeenMillis = nowMillis;
            return false;
        }
        long delta = nowMillis - lastSeenMillis;
        boolean capped = false;
        if (delta > MAX_CREDIT_STEP_MILLIS) {
            delta = MAX_CREDIT_STEP_MILLIS;
            capped = true;
            cappedCredits++;
        }
        lastSeenMillis = nowMillis;
        if (delta > 0) {
            GameEntry e = games.get(activeGameId);
            e.playtimeMillis = saturatingAdd(e.playtimeMillis, delta, MAX_TRACKED_MILLIS);
            totalMillis = saturatingAdd(totalMillis, delta, MAX_TRACKED_MILLIS);
            continuousMillis = saturatingAdd(continuousMillis, delta, MAX_CONTINUOUS_MILLIS);
            sessionMillis = saturatingAdd(sessionMillis, delta, MAX_TRACKED_MILLIS);
            if (sessionMillis > longestSessionMillis) {
                longestSessionMillis = sessionMillis;
            }
            statsVersion++;
        }
        if (capped) {
            state = SessionState.PAUSED;
        }
        return capped;
    }

    private void maybeQueueBanner() {
        if (!enabled || state == SessionState.IDLE) return;
        if (continuousMillis < nextDueContinuous) return;
        if (!bannerQueue.isEmpty()) return; // coalesce: one pending banner
        if (bannerQueue.size() >= MAX_BANNER_QUEUE) return;
        bannerQueue.addLast(new Banner(++bannerSequence, continuousMillis,
                "break.reminder", Delivery.BANNER_QUEUE));
        statsVersion++;
    }

    // ---- session lifecycle --------------------------------------------------
    public Result startSession(String gameId, long nowMillis) {
        Objects.requireNonNull(gameId, "gameId");
        if (!validGameId(gameId)) return Result.REJECTED_RANGE;
        if (state != SessionState.IDLE) return Result.REJECTED_STATE;
        if (!acceptClock(nowMillis)) return Result.REJECTED_SKEW;
        GameEntry e = games.get(gameId);
        if (e == null) {
            if (games.size() >= MAX_GAMES) return Result.REJECTED_LIMIT;
            e = new GameEntry();
            games.put(gameId, e);
        }
        // A long enough gap since the last session counts as a rest.
        if (lastStopMillis >= 0 && nowMillis - lastStopMillis >= REST_GAP_MILLIS) {
            continuousMillis = 0;
            cycleBaseContinuous = 0;
            snoozesUsed = 0;
            bannerQueue.clear();
            recomputeDue();
        }
        e.sessions = saturatingAdd(e.sessions, 1, Long.MAX_VALUE / 2);
        totalSessions = saturatingAdd(totalSessions, 1, Long.MAX_VALUE / 2);
        activeGameId = gameId;
        sessionMillis = 0;
        state = SessionState.RUNNING;
        lastSeenMillis = nowMillis;
        statsVersion++;
        return Result.OK;
    }

    public Result pauseSession(long nowMillis) {
        if (state != SessionState.RUNNING) return Result.REJECTED_STATE;
        if (!acceptClock(nowMillis)) return Result.REJECTED_SKEW;
        creditTo(nowMillis);
        if (state == SessionState.RUNNING) state = SessionState.PAUSED;
        maybeQueueBanner();
        return Result.OK;
    }

    public Result resumeSession(long nowMillis) {
        if (state != SessionState.PAUSED) return Result.REJECTED_STATE;
        if (!acceptClock(nowMillis)) return Result.REJECTED_SKEW;
        lastSeenMillis = nowMillis; // paused span is never credited
        state = SessionState.RUNNING;
        return Result.OK;
    }

    public Result stopSession(long nowMillis) {
        if (state == SessionState.IDLE) return Result.REJECTED_STATE;
        if (!acceptClock(nowMillis)) return Result.REJECTED_SKEW;
        creditTo(nowMillis);
        state = SessionState.IDLE;
        activeGameId = null;
        lastStopMillis = nowMillis;
        statsVersion++;
        return Result.OK;
    }

    /** Periodic caller tick: credits running time, queues banner if due. */
    public Result tick(long nowMillis) {
        if (state == SessionState.IDLE) {
            if (!acceptClock(nowMillis)) return Result.REJECTED_SKEW;
            lastSeenMillis = nowMillis;
            return Result.OK;
        }
        if (!acceptClock(nowMillis)) return Result.REJECTED_SKEW;
        creditTo(nowMillis);
        maybeQueueBanner();
        return Result.OK;
    }

    // ---- banner actions -----------------------------------------------------
    /** Next pending banner, or null. Peeking never interrupts gameplay. */
    public Banner peekBanner() {
        return bannerQueue.peekFirst();
    }

    public int bannerQueueDepth() {
        return bannerQueue.size();
    }

    /** Player takes a break: clears banner, resets the reminder cycle. */
    public Result takeBreak() {
        if (bannerQueue.isEmpty() && continuousMillis == 0) {
            return Result.REJECTED_STATE;
        }
        bannerQueue.pollFirst();
        continuousMillis = 0;
        cycleBaseContinuous = 0;
        snoozesUsed = 0;
        recomputeDue();
        statsVersion++;
        return Result.OK;
    }

    /**
     * Snooze the pending banner. Bounded: after maxSnoozes snoozes in a
     * cycle the banner stays queued until a break is taken. The game is
     * never blocked and no modal is ever shown.
     */
    public Result snoozeBanner() {
        if (bannerQueue.isEmpty()) return Result.REJECTED_STATE;
        if (snoozesUsed >= maxSnoozes) return Result.REJECTED_SNOOZE_LIMIT;
        bannerQueue.pollFirst();
        snoozesUsed++;
        nextDueContinuous = saturatingAdd(continuousMillis,
                snoozeMinutes * 60_000L, MAX_CONTINUOUS_MILLIS);
        statsVersion++;
        return Result.OK;
    }

    // ---- config -------------------------------------------------------------
    public void setMode(Mode newMode) {
        mode = Objects.requireNonNull(newMode, "mode");
        recomputeDue(); // effective interval may change with mode
    }

    public Mode mode() { return mode; }

    public void setEnabled(boolean on) {
        enabled = on;
        if (!on) bannerQueue.clear(); // turning off drops pending banners
    }

    public boolean enabled() { return enabled; }

    public Result setPreset(IntervalPreset p) {
        preset = Objects.requireNonNull(p, "preset");
        recomputeDue();
        return Result.OK;
    }

    /** Pro only. */
    public Result setCustomIntervalMinutes(int minutes) {
        if (mode != Mode.PRO) return Result.REJECTED_MODE;
        if (minutes < MIN_CUSTOM_INTERVAL_MIN || minutes > MAX_CUSTOM_INTERVAL_MIN) {
            return Result.REJECTED_RANGE;
        }
        customIntervalMinutes = minutes;
        recomputeDue();
        return Result.OK;
    }

    /** Pro only. */
    public Result setSnoozeMinutes(int minutes) {
        if (mode != Mode.PRO) return Result.REJECTED_MODE;
        if (minutes < MIN_SNOOZE_MIN || minutes > MAX_SNOOZE_MIN) {
            return Result.REJECTED_RANGE;
        }
        snoozeMinutes = minutes;
        return Result.OK;
    }

    /** Pro only. */
    public Result setMaxSnoozes(int n) {
        if (mode != Mode.PRO) return Result.REJECTED_MODE;
        if (n < 0 || n > MAX_SNOOZES_LIMIT) return Result.REJECTED_RANGE;
        maxSnoozes = n;
        return Result.OK;
    }

    // ---- views --------------------------------------------------------------
    public SimpleView simpleView() {
        long remaining = Math.max(0, nextDueContinuous - continuousMillis);
        long minutes = (remaining + 59_999) / 60_000;
        return new SimpleView(enabled, preset, minutes, !bannerQueue.isEmpty());
    }

    public ProView proView() {
        List<GameStat> list = new ArrayList<>();
        for (Map.Entry<String, GameEntry> en : games.entrySet()) {
            list.add(new GameStat(en.getKey(), en.getValue().playtimeMillis,
                    en.getValue().sessions));
        }
        list.sort(Comparator.comparingLong(GameStat::playtimeMillis).reversed()
                .thenComparing(GameStat::gameId));
        return new ProView(enabled, effectiveIntervalMinutes(),
                customIntervalMinutes, snoozeMinutes, maxSnoozes, snoozesUsed,
                totalMillis, totalSessions, longestSessionMillis,
                continuousMillis, skewRejections, cappedCredits,
                List.copyOf(list));
    }

    public SessionState sessionState() { return state; }
    public long totalMillis() { return totalMillis; }
    public long continuousMillis() { return continuousMillis; }

    public long gameMillis(String gameId) {
        GameEntry e = games.get(gameId);
        return e == null ? 0 : e.playtimeMillis;
    }

    // ---- confirm-gated reset / import ---------------------------------------
    /**
     * Issue a single-use confirm token for a destructive stats action.
     * The token is bound to the action and the current stats version; any
     * stats mutation after issue makes it stale. The UI must show an
     * explicit confirm prompt before calling this.
     */
    public String requestConfirmToken(ConfirmAction action) {
        Objects.requireNonNull(action, "action");
        confirmNonce++;
        pendingAction = action;
        pendingVersion = statsVersion;
        pendingToken = "confirm-" + action.name() + "-" + statsVersion
                + "-" + confirmNonce;
        return pendingToken;
    }

    private boolean consumeToken(ConfirmAction action, String token) {
        boolean ok = token != null && token.equals(pendingToken)
                && action == pendingAction && pendingVersion == statsVersion;
        pendingToken = null;
        pendingAction = null;
        pendingVersion = -1;
        return ok;
    }

    /**
     * Clear playtime stats only. Config (enabled/preset/custom) is kept.
     * Saves are not held by this model and cannot be affected.
     * Requires an explicit, fresh confirm token; idle session only.
     */
    public Result resetStats(String confirmToken) {
        if (state != SessionState.IDLE) return Result.REJECTED_STATE;
        if (!consumeToken(ConfirmAction.RESET_STATS, confirmToken)) {
            return Result.REJECTED_CONFIRM;
        }
        games.clear();
        totalMillis = 0;
        totalSessions = 0;
        longestSessionMillis = 0;
        continuousMillis = 0;
        cycleBaseContinuous = 0;
        snoozesUsed = 0;
        skewRejections = 0;
        cappedCredits = 0;
        bannerQueue.clear();
        recomputeDue();
        statsVersion++;
        return Result.OK;
    }

    // ---- validated local export / import ------------------------------------
    static long fnv1a64(String s) {
        long h = 0xcbf29ce484222325L;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= (b & 0xffL);
            h *= 0x100000001b3L;
        }
        return h;
    }

    /**
     * Deterministic, checksummed, local-only stats export. Contains only
     * game ids and counters: no account, device, or telemetry fields.
     */
    public String exportStats() {
        StringBuilder sb = new StringBuilder();
        sb.append("DREAMPLAY-PLAYTIME-STATS v1\n");
        sb.append("totalMillis=").append(totalMillis).append('\n');
        sb.append("totalSessions=").append(totalSessions).append('\n');
        sb.append("longestSessionMillis=").append(longestSessionMillis).append('\n');
        List<String> ids = new ArrayList<>(games.keySet());
        ids.sort(null);
        for (String id : ids) {
            GameEntry e = games.get(id);
            sb.append("game ").append(id).append(' ')
              .append(e.playtimeMillis).append(' ')
              .append(e.sessions).append('\n');
        }
        String body = sb.toString();
        return body + "checksum=" + Long.toHexString(fnv1a64(body)) + "\nend\n";
    }

    private static Long parseBounded(String s, long max) {
        if (s == null || s.isEmpty() || s.length() > 19) return null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return null;
        }
        if (s.length() > 1 && s.charAt(0) == '0') return null; // non-canonical
        try {
            long v = Long.parseLong(s);
            return v <= max ? v : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * Replace stats from an export payload after strict validation:
     * header, canonical bounded numbers, unique valid game ids, game-count
     * cap, checksum, exact terminator, no trailing data. Requires a fresh
     * IMPORT_STATS confirm token and an idle session. On any failure the
     * current stats are untouched.
     */
    public Result importStats(String payload, String confirmToken) {
        Objects.requireNonNull(payload, "payload");
        if (state != SessionState.IDLE) return Result.REJECTED_STATE;
        if (!consumeToken(ConfirmAction.IMPORT_STATS, confirmToken)) {
            return Result.REJECTED_CONFIRM;
        }
        String[] lines = payload.split("\n", -1);
        // header + 3 counters + >=0 games + checksum + end + final empty
        if (lines.length < 7) return Result.REJECTED_DATA;
        if (!lines[0].equals("DREAMPLAY-PLAYTIME-STATS v1")) return Result.REJECTED_DATA;
        if (!lines[lines.length - 1].isEmpty()
                || !lines[lines.length - 2].equals("end")) return Result.REJECTED_DATA;
        String checksumLine = lines[lines.length - 3];
        if (!checksumLine.startsWith("checksum=")) return Result.REJECTED_DATA;
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < lines.length - 3; i++) {
            body.append(lines[i]).append('\n');
        }
        if (!checksumLine.substring("checksum=".length())
                .equals(Long.toHexString(fnv1a64(body.toString())))) {
            return Result.REJECTED_DATA;
        }
        if (!lines[1].startsWith("totalMillis=")) return Result.REJECTED_DATA;
        if (!lines[2].startsWith("totalSessions=")) return Result.REJECTED_DATA;
        if (!lines[3].startsWith("longestSessionMillis=")) return Result.REJECTED_DATA;
        Long total = parseBounded(lines[1].substring(12), MAX_TRACKED_MILLIS);
        Long sessions = parseBounded(lines[2].substring(14), Long.MAX_VALUE / 2);
        Long longest = parseBounded(lines[3].substring(21), MAX_TRACKED_MILLIS);
        if (total == null || sessions == null || longest == null) {
            return Result.REJECTED_DATA;
        }
        Map<String, GameEntry> parsed = new LinkedHashMap<>();
        for (int i = 4; i < lines.length - 3; i++) {
            String[] parts = lines[i].split(" ", -1);
            if (parts.length != 4 || !parts[0].equals("game")) return Result.REJECTED_DATA;
            if (!validGameId(parts[1]) || parsed.containsKey(parts[1])) {
                return Result.REJECTED_DATA;
            }
            Long millis = parseBounded(parts[2], MAX_TRACKED_MILLIS);
            Long gameSessions = parseBounded(parts[3], Long.MAX_VALUE / 2);
            if (millis == null || gameSessions == null) return Result.REJECTED_DATA;
            GameEntry e = new GameEntry();
            e.playtimeMillis = millis;
            e.sessions = gameSessions;
            parsed.put(parts[1], e);
            if (parsed.size() > MAX_GAMES) return Result.REJECTED_DATA;
        }
        games.clear();
        games.putAll(parsed);
        totalMillis = total;
        totalSessions = sessions;
        longestSessionMillis = longest;
        continuousMillis = 0;
        cycleBaseContinuous = 0;
        snoozesUsed = 0;
        bannerQueue.clear();
        recomputeDue();
        statsVersion++;
        return Result.OK;
    }
}
