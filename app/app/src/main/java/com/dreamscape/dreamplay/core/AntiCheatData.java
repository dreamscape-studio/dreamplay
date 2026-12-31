package com.dreamscape.dreamplay.core;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Technique 5 (data side): AreWeAntiCheatYet-style anti-cheat status per
 * game, shown as an explicit warning before launch. DreamPlay never
 * bypasses anti-cheat; this data exists so the user is told honestly
 * when a title is unlikely to run under Wine/Box64 at all.
 *
 * <p>Rules: unknown game = UNKNOWN (never "safe"); every record carries
 * source + date and stale data warns instead of reassuring; the dataset
 * itself is not bundled until its pin, hash and contribution scope are
 * verified (see TechniqueRegistry). The parser accepts the upstream
 * games.json shape (array of objects) and a DreamPlay wrapper object.
 */
public final class AntiCheatData {
    public enum Status {
        /** Anti-cheat works under Wine/Linux per the record. */
        SUPPORTED,
        /** Works with caveats (e.g. single-player only). */
        PARTIAL,
        /** Anti-cheat blocks Wine/Linux (often kernel-level). */
        BLOCKED,
        /** No record, or record too old to trust. */
        UNKNOWN
    }

    public record Record(String gameName, String antiCheat, Status status,
                         String source, LocalDate recordedOn, String note) {
        public Record {
            Objects.requireNonNull(gameName, "gameName");
            Objects.requireNonNull(status, "status");
        }
    }

    public record Warning(Status status, String message, boolean stale) {}

    /** Records older than this are reported as stale, not as fact. */
    public static final long STALE_AFTER_DAYS = 180;

    private final Map<String, Record> byNormalizedName;
    private final String datasetPin;

    private AntiCheatData(Map<String, Record> records, String datasetPin) {
        this.byNormalizedName = Map.copyOf(records);
        this.datasetPin = datasetPin;
    }

    public int size() { return byNormalizedName.size(); }
    public String datasetPin() { return datasetPin; }

    private static String normalize(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ").trim();
    }

    /**
     * Parse games.json text. Accepts a top-level array, or an object with
     * a "games" array. Each entry needs a name; status is mapped from the
     * upstream vocabulary (Supported/Running/Denied/Broken/Planned).
     * Malformed entries are skipped and counted in {@link #size()} only
     * when valid; a wholly unparseable document throws.
     */
    @SuppressWarnings("unchecked")
    public static AntiCheatData parse(String json, String datasetPin) {
        Objects.requireNonNull(json, "json");
        if (datasetPin == null || datasetPin.isBlank())
            throw new IllegalArgumentException("dataset pin is required (provenance)");
        Object root = JsonMini.parse(json);
        List<Object> games;
        if (root instanceof List<?> list) {
            games = (List<Object>) list;
        } else if (root instanceof Map<?, ?> map && map.get("games") instanceof List<?> list) {
            games = (List<Object>) list;
        } else {
            throw new IllegalArgumentException("anti-cheat data must be an array or {games:[...]}");
        }
        Map<String, Record> records = new LinkedHashMap<>();
        for (Object item : games) {
            if (!(item instanceof Map<?, ?> m)) continue;
            String name = str(m.get("name"));
            if (name == null || name.isBlank()) continue;
            String antiCheat = str(m.get("anticheats"));
            if (antiCheat == null) antiCheat = str(m.get("antiCheat"));
            Status status = mapStatus(str(m.get("status")));
            String source = str(m.get("url"));
            if (source == null) source = str(m.get("source"));
            LocalDate date = parseDate(str(m.get("date")));
            if (date == null) date = parseDate(str(m.get("recordedOn")));
            String note = str(m.get("notes"));
            if (note == null) note = str(m.get("note"));
            records.put(normalize(name), new Record(name.trim(),
                    antiCheat == null ? "" : antiCheat.trim(), status,
                    source == null ? "" : source.trim(), date,
                    note == null ? "" : note.trim()));
        }
        return new AntiCheatData(records, datasetPin);
    }

    private static String str(Object o) { return o instanceof String s ? s : null; }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim().substring(0, Math.min(10, s.trim().length()))); }
        catch (RuntimeException e) { return null; }
    }

    static Status mapStatus(String raw) {
        if (raw == null) return Status.UNKNOWN;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "supported", "running" -> Status.SUPPORTED;
            case "planned", "partial" -> Status.PARTIAL;
            case "denied", "broken", "blocked" -> Status.BLOCKED;
            default -> Status.UNKNOWN;
        };
    }

    /** Pre-launch warning for a game. Never claims safety without a fresh record. */
    public Warning warningFor(String gameName, LocalDate today) {
        Objects.requireNonNull(today, "today");
        Record r = byNormalizedName.get(normalize(gameName));
        if (r == null)
            return new Warning(Status.UNKNOWN,
                    "Anti-cheat status for this game is unknown. DreamPlay does not bypass "
                            + "anti-cheat; online play may be blocked by the game itself.", false);
        boolean stale = r.recordedOn() == null
                || ChronoUnit.DAYS.between(r.recordedOn(), today) > STALE_AFTER_DAYS;
        String ac = r.antiCheat().isBlank() ? "its anti-cheat" : r.antiCheat();
        String base = switch (r.status()) {
            case SUPPORTED -> ac + " is recorded as working under Wine/Linux"
                    + (r.recordedOn() != null ? " (" + r.recordedOn() + ")" : "") + ".";
            case PARTIAL -> ac + " is recorded as partial under Wine/Linux; "
                    + "some modes may not work.";
            case BLOCKED -> ac + " is recorded as blocking Wine/Linux. This game will "
                    + "probably not run here, and DreamPlay will not bypass anti-cheat.";
            case UNKNOWN -> "Anti-cheat status for this game is unknown.";
        };
        if (stale)
            base += " This record is old or undated, so treat it as a hint, not a promise.";
        return new Warning(stale && r.status() == Status.SUPPORTED ? Status.UNKNOWN : r.status(),
                base, stale);
    }

    /** All records, for the Pro/data screen. */
    public List<Record> records() { return new ArrayList<>(byNormalizedName.values()); }
}
