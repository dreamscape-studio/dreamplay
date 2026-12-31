package com.dreamscape.dreamplay.core;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Staging JVM-only input remapping conflict detector model. See SPEC.md. */
public final class RemapModel {
    private RemapModel() {}

    public static final int MAX_BINDINGS = 256;
    public static final int MAX_CHORD_PARTNERS = 3;
    public static final int MAX_IMPORT_CHARS = 65536;
    public static final int MAX_IMPORT_LINES = 300;
    public static final int MAX_LINE_CHARS = 256;
    public static final int FORMAT_VERSION = 1;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    public static final Set<String> DEFAULT_RESERVED = Set.of(
            "SYS_HOME", "SYS_POWER", "SYS_VOLUME_UP", "SYS_VOLUME_DOWN", "SYS_BACK");
    public static final Set<String> DEFAULT_EXCLUSIVE = Set.of(
            "MOVE_FORWARD", "MOVE_BACK", "MOVE_LEFT", "MOVE_RIGHT");

    public enum Mode { SIMPLE, PRO }
    public enum ConflictKind {
        DUPLICATE_SOURCE(false), DUPLICATE_EXCLUSIVE_TARGET(false),
        CHORD_CONFLICT(false), RESERVED_SOURCE(true),
        SELF_CHORD(true), INVALID_ID(true);
        public final boolean hard;
        ConflictKind(boolean hard) { this.hard = hard; }
    }

    public record Conflict(ConflictKind kind, String detail) {
        public boolean hard() { return kind.hard; }
    }

    public record Binding(String source, String target, Set<String> chord) {
        public Binding {
            chord = chord == null ? Set.of() : Set.copyOf(chord);
        }
        public Binding(String source, String target) { this(source, target, Set.of()); }
        public Set<String> trigger() {
            Set<String> t = new TreeSet<>(chord);
            if (source != null) t.add(source);
            return t;
        }
    }

    public record Profile(String gameId, List<Binding> bindings,
                          Set<String> exclusiveTargets, Set<String> reservedSources) {
        public Profile {
            bindings = bindings == null ? List.of() : List.copyOf(bindings);
            exclusiveTargets = exclusiveTargets == null ? Set.of() : Set.copyOf(exclusiveTargets);
            reservedSources = reservedSources == null ? Set.of() : Set.copyOf(reservedSources);
        }
    }

    public record SaveResult(boolean saved, List<Conflict> conflicts, String reason) {}
    public record PendingImport(Profile profile, List<Conflict> conflicts) {}

    static boolean validId(String s) { return s != null && ID.matcher(s).matches(); }

    // ---------- Conflict detection ----------
    public static List<Conflict> detect(Profile p) {
        List<Conflict> out = new ArrayList<>();
        if (!validId(p.gameId())) out.add(new Conflict(ConflictKind.INVALID_ID, "gameId=" + p.gameId()));
        if (p.bindings().size() > MAX_BINDINGS)
            out.add(new Conflict(ConflictKind.INVALID_ID, "bindings=" + p.bindings().size() + ">" + MAX_BINDINGS));
        for (String e : p.exclusiveTargets())
            if (!validId(e)) out.add(new Conflict(ConflictKind.INVALID_ID, "exclusive=" + e));
        for (String r : p.reservedSources())
            if (!validId(r)) out.add(new Conflict(ConflictKind.INVALID_ID, "reserved=" + r));

        List<Binding> bs = p.bindings();
        for (Binding b : bs) {
            if (!validId(b.source())) out.add(new Conflict(ConflictKind.INVALID_ID, "source=" + b.source()));
            if (!validId(b.target())) out.add(new Conflict(ConflictKind.INVALID_ID, "target=" + b.target()));
            if (b.chord().size() > MAX_CHORD_PARTNERS)
                out.add(new Conflict(ConflictKind.INVALID_ID, "chordSize=" + b.chord().size() + " source=" + b.source()));
            for (String c : b.chord())
                if (!validId(c)) out.add(new Conflict(ConflictKind.INVALID_ID, "chord=" + c));
            if (b.source() != null && b.chord().contains(b.source()))
                out.add(new Conflict(ConflictKind.SELF_CHORD, "source=" + b.source()));
            for (String member : b.trigger())
                if (p.reservedSources().contains(member))
                    out.add(new Conflict(ConflictKind.RESERVED_SOURCE, "control=" + member + " target=" + b.target()));
        }
        for (int i = 0; i < bs.size(); i++) {
            for (int j = i + 1; j < bs.size(); j++) {
                Set<String> a = bs.get(i).trigger(), c = bs.get(j).trigger();
                if (a.equals(c)) {
                    out.add(new Conflict(ConflictKind.DUPLICATE_SOURCE,
                            "trigger=" + a + " targets=" + bs.get(i).target() + "," + bs.get(j).target()));
                } else if (a.containsAll(c) || c.containsAll(a)) {
                    out.add(new Conflict(ConflictKind.CHORD_CONFLICT,
                            "triggers=" + a + " vs " + c));
                }
            }
        }
        Map<String, Integer> targetCounts = new LinkedHashMap<>();
        for (Binding b : bs) targetCounts.merge(b.target(), 1, Integer::sum);
        for (Map.Entry<String, Integer> e : targetCounts.entrySet())
            if (e.getValue() > 1 && p.exclusiveTargets().contains(e.getKey()))
                out.add(new Conflict(ConflictKind.DUPLICATE_EXCLUSIVE_TARGET,
                        "target=" + e.getKey() + " count=" + e.getValue()));

        out.sort(Comparator.comparing((Conflict c) -> c.kind().name()).thenComparing(Conflict::detail));
        return List.copyOf(out);
    }

    public static boolean hasHard(List<Conflict> cs) { return cs.stream().anyMatch(Conflict::hard); }

    // ---------- Presets ----------
    public static List<String> presetNames() { return List.of("DEFAULT", "LEFT_HANDED", "GAMEPAD"); }

    public static Profile preset(String name, String gameId) {
        List<Binding> bs = switch (name) {
            case "DEFAULT" -> List.of(
                    new Binding("KEY_W", "MOVE_FORWARD"), new Binding("KEY_S", "MOVE_BACK"),
                    new Binding("KEY_A", "MOVE_LEFT"), new Binding("KEY_D", "MOVE_RIGHT"),
                    new Binding("KEY_SPACE", "JUMP"), new Binding("KEY_E", "INTERACT"),
                    new Binding("PAD_A", "JUMP"), new Binding("PAD_B", "BACK"));
            case "LEFT_HANDED" -> List.of(
                    new Binding("KEY_UP", "MOVE_FORWARD"), new Binding("KEY_DOWN", "MOVE_BACK"),
                    new Binding("KEY_LEFT", "MOVE_LEFT"), new Binding("KEY_RIGHT", "MOVE_RIGHT"),
                    new Binding("KEY_ENTER", "JUMP"), new Binding("KEY_SLASH", "INTERACT"),
                    new Binding("PAD_A", "JUMP"), new Binding("PAD_B", "BACK"));
            case "GAMEPAD" -> List.of(
                    new Binding("PAD_DPAD_UP", "MOVE_FORWARD"), new Binding("PAD_DPAD_DOWN", "MOVE_BACK"),
                    new Binding("PAD_DPAD_LEFT", "MOVE_LEFT"), new Binding("PAD_DPAD_RIGHT", "MOVE_RIGHT"),
                    new Binding("PAD_A", "JUMP"), new Binding("PAD_X", "INTERACT"),
                    new Binding("PAD_B", "BACK"));
            default -> throw new IllegalArgumentException("unknown preset: " + name);
        };
        return new Profile(gameId, bs, DEFAULT_EXCLUSIVE, DEFAULT_RESERVED);
    }

    // ---------- Store + editor ----------
    public static final class Store {
        private final Map<String, Profile> saved = new LinkedHashMap<>();
        private final List<PendingImport> pending = new ArrayList<>();

        public Profile savedProfile(String gameId) {
            return saved.getOrDefault(gameId, preset("DEFAULT", gameId));
        }
        public boolean hasSaved(String gameId) { return saved.containsKey(gameId); }
        public Editor editor(String gameId, Mode mode) {
            if (!validId(gameId)) throw new IllegalArgumentException("invalid gameId: " + gameId);
            return new Editor(this, gameId, mode, savedProfile(gameId));
        }

        /** Parse + validate only. Never applies; see confirmImport. */
        public PendingImport importRemap(String text) {
            Profile p = parseImport(text);
            PendingImport pi = new PendingImport(p, detect(p));
            pending.add(pi);
            return pi;
        }
        public SaveResult confirmImport(PendingImport pi, boolean confirmConflicts) {
            boolean known = false;
            for (PendingImport q : pending) if (q == pi) known = true;
            if (!known) return new SaveResult(false, List.of(), "unknown or already-consumed pending import");
            List<Conflict> cs = detect(pi.profile());
            if (hasHard(cs)) return new SaveResult(false, cs, "hard conflicts blocked");
            if (!cs.isEmpty() && !confirmConflicts)
                return new SaveResult(false, cs, "conflicts require explicit confirm");
            pending.removeIf(q -> q == pi);
            saved.put(pi.profile().gameId(), pi.profile());
            return new SaveResult(true, cs, "import applied on explicit confirm");
        }
        public boolean discardImport(PendingImport pi) {
            int before = pending.size();
            pending.removeIf(q -> q == pi);
            return pending.size() != before;
        }
        public int pendingCount() { return pending.size(); }

        public String exportRemap(String gameId) {
            Profile p = savedProfile(gameId);
            StringBuilder sb = new StringBuilder();
            sb.append("DREAMPLAY-REMAP v").append(FORMAT_VERSION).append('\n');
            sb.append("game=").append(p.gameId()).append('\n');
            sb.append("exclusive=").append(csv(p.exclusiveTargets())).append('\n');
            sb.append("reserved=").append(csv(p.reservedSources())).append('\n');
            for (Binding b : p.bindings())
                sb.append("bind=").append(b.source()).append('>').append(b.target())
                  .append('>').append(csv(b.chord())).append('\n');
            sb.append("end\n");
            return sb.toString();
        }
        private static String csv(Set<String> s) {
            return s.isEmpty() ? "-" : String.join(",", new TreeSet<>(s));
        }
    }

    public static final class Editor {
        private final Store store;
        private final String gameId;
        private final Mode mode;
        private Profile draft;

        private Editor(Store store, String gameId, Mode mode, Profile draft) {
            this.store = store; this.gameId = gameId; this.mode = mode; this.draft = draft;
        }
        public Profile draft() { return draft; }
        public List<Conflict> conflicts() { return detect(draft); }

        public void applyPreset(String name) { draft = preset(name, gameId); }

        /** Always available, both modes, any draft state. Draft only. */
        public void reset() { draft = preset("DEFAULT", gameId); }

        /** Simple's only edit besides presets; also allowed in Pro. */
        public void swapTwoControls(String sourceA, String sourceB) {
            if (sourceA == null || sourceA.equals(sourceB))
                throw new IllegalArgumentException("swap needs two distinct controls");
            List<Binding> bs = new ArrayList<>(draft.bindings());
            int ia = solePlainIndex(bs, sourceA), ib = solePlainIndex(bs, sourceB);
            Binding a = bs.get(ia), b = bs.get(ib);
            bs.set(ia, new Binding(a.source(), b.target(), a.chord()));
            bs.set(ib, new Binding(b.source(), a.target(), b.chord()));
            draft = new Profile(gameId, bs, draft.exclusiveTargets(), draft.reservedSources());
        }
        private static int solePlainIndex(List<Binding> bs, String source) {
            int found = -1;
            for (int i = 0; i < bs.size(); i++) {
                if (bs.get(i).source().equals(source)) {
                    if (found >= 0 || !bs.get(i).chord().isEmpty())
                        throw new IllegalArgumentException("swap refused: " + source + " not a sole plain binding");
                    found = i;
                }
            }
            if (found < 0) throw new IllegalArgumentException("swap refused: no binding for " + source);
            return found;
        }

        private void requirePro(String op) {
            if (mode != Mode.PRO)
                throw new IllegalStateException(op + " refused in Simple: presets + swap-two-controls only");
        }
        /** Pro: replace any binding with the identical trigger, else add. */
        public void remap(String source, String target, Set<String> chord) {
            requirePro("remap");
            Binding nb = new Binding(source, target, chord);
            List<Binding> bs = new ArrayList<>();
            for (Binding b : draft.bindings()) if (!b.trigger().equals(nb.trigger())) bs.add(b);
            bs.add(nb);
            draft = new Profile(gameId, bs, draft.exclusiveTargets(), draft.reservedSources());
        }
        /** Pro: append even if it duplicates (detector reports it). */
        public void addBinding(Binding b) {
            requirePro("addBinding");
            List<Binding> bs = new ArrayList<>(draft.bindings());
            bs.add(b);
            draft = new Profile(gameId, bs, draft.exclusiveTargets(), draft.reservedSources());
        }
        public void removeBinding(String source, Set<String> chord) {
            requirePro("removeBinding");
            Set<String> trigger = new Binding(source, "X", chord).trigger();
            List<Binding> bs = new ArrayList<>();
            for (Binding b : draft.bindings()) if (!b.trigger().equals(trigger)) bs.add(b);
            draft = new Profile(gameId, bs, draft.exclusiveTargets(), draft.reservedSources());
        }

        public SaveResult save(boolean confirmConflicts) {
            List<Conflict> cs = conflicts();
            if (hasHard(cs)) return new SaveResult(false, cs, "hard conflicts blocked");
            if (!cs.isEmpty() && !confirmConflicts)
                return new SaveResult(false, cs, "conflicts require explicit confirm");
            store.saved.put(gameId, draft);
            return new SaveResult(true, cs, cs.isEmpty() ? "saved clean" : "saved with confirmed conflicts");
        }
    }

    // ---------- Import parsing (validated, caps, version refusal) ----------
    public static Profile parseImport(String text) {
        if (text == null || text.isEmpty()) throw new IllegalArgumentException("empty import");
        if (text.length() > MAX_IMPORT_CHARS)
            throw new IllegalArgumentException("import too large: " + text.length() + ">" + MAX_IMPORT_CHARS);
        String[] lines = text.split("\n", -1);
        if (lines.length > MAX_IMPORT_LINES)
            throw new IllegalArgumentException("too many lines: " + lines.length);
        for (String line : lines)
            if (line.length() > MAX_LINE_CHARS)
                throw new IllegalArgumentException("line too long: " + line.length());
        String header = lines[0].trim();
        if (!header.startsWith("DREAMPLAY-REMAP v"))
            throw new IllegalArgumentException("bad header: " + header);
        String ver = header.substring("DREAMPLAY-REMAP v".length()).trim();
        if (!ver.equals(Integer.toString(FORMAT_VERSION)))
            throw new IllegalArgumentException("unknown version refused: v" + ver);

        String game = null;
        Set<String> exclusive = null, reserved = null;
        List<Binding> bs = new ArrayList<>();
        boolean ended = false;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (ended) {
                if (!line.isEmpty()) throw new IllegalArgumentException("content after end");
                continue;
            }
            if (line.equals("end")) { ended = true; continue; }
            if (line.startsWith("game=")) {
                if (game != null) throw new IllegalArgumentException("duplicate game");
                game = line.substring(5);
            } else if (line.startsWith("exclusive=")) {
                if (exclusive != null) throw new IllegalArgumentException("duplicate exclusive");
                exclusive = parseCsv(line.substring(10));
            } else if (line.startsWith("reserved=")) {
                if (reserved != null) throw new IllegalArgumentException("duplicate reserved");
                reserved = parseCsv(line.substring(9));
            } else if (line.startsWith("bind=")) {
                String[] parts = line.substring(5).split(">", -1);
                if (parts.length != 3) throw new IllegalArgumentException("bad bind line: " + line);
                bs.add(new Binding(parts[0], parts[1], parseCsv(parts[2])));
                if (bs.size() > MAX_BINDINGS)
                    throw new IllegalArgumentException("too many bindings: >" + MAX_BINDINGS);
            } else {
                throw new IllegalArgumentException("unknown line: " + line);
            }
        }
        if (!ended) throw new IllegalArgumentException("missing end");
        if (game == null || exclusive == null || reserved == null)
            throw new IllegalArgumentException("missing game/exclusive/reserved");
        // Id validity is a hard conflict at save/confirm time, but a malformed
        // gameId cannot even be keyed safely: refuse it at parse time.
        if (!validId(game)) throw new IllegalArgumentException("invalid gameId: " + game);
        return new Profile(game, bs, exclusive, reserved);
    }

    private static Set<String> parseCsv(String s) {
        if (s.equals("-")) return Set.of();
        if (s.isEmpty()) throw new IllegalArgumentException("empty csv (use -)");
        Set<String> out = new LinkedHashSet<>();
        for (String part : s.split(",", -1)) {
            if (part.isEmpty()) throw new IllegalArgumentException("empty csv member");
            if (!out.add(part)) throw new IllegalArgumentException("duplicate csv member: " + part);
        }
        return out;
    }
}
