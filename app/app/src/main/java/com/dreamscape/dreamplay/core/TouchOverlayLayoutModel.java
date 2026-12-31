package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * DreamPlay touch-overlay layout persistence model (staging, pure Java 17).
 *
 * Per-game named layouts of on-screen buttons. Coordinates are normalised:
 * x/y are fractions of screen width/height in [0,1]; width/height are
 * fractions of the screen short edge (so buttons stay square-ish in either
 * orientation). Bounds are conservative: x+width<=1 and y+height<=1 always,
 * so a layout can never place a button off the short axis.
 *
 * Rights: Simple may choose/apply/reset (and read/export); only Pro may
 * create, duplicate, rename, edit, delete or import layouts. The factory
 * default is immutable and reset-to-default is always available in both
 * modes. Import is two-step: stageImport validates without mutating the
 * store, confirmImport adds+applies only with explicit user confirmation.
 * Nothing in this model auto-applies an imported layout.
 *
 * No Android APIs, no network, no file IO, no stored credentials. The
 * export text format is the persistence payload a caller stores; parsing it
 * back is always validated and fail-closed.
 */
public final class TouchOverlayLayoutModel {
    private TouchOverlayLayoutModel() {}

    public enum Mode { SIMPLE, PRO }

    public static final int CURRENT_VERSION = 1;
    public static final String DEFAULT_ID = "default";
    public static final String DEFAULT_NAME = "Default";
    public static final int MAX_BUTTONS = 32;
    public static final int MAX_LAYOUTS_PER_GAME = 16;
    public static final int MAX_ID_LEN = 64;
    public static final int MAX_NAME_LEN = 48;
    public static final int MAX_LABEL_LEN = 24;
    public static final int MAX_IMPORT_CHARS = 16384;
    public static final int MAX_EXPORT_BYTES = 16384;
    public static final double MIN_BUTTON_SIZE = 0.02;
    public static final double MAX_BUTTON_SIZE = 0.40;
    public static final double MIN_OPACITY = 0.10; // never fully invisible
    public static final double MAX_OPACITY = 1.0;
    public static final double MIN_TARGET_DP = 48.0; // accessibility minimum
    private static final double EPS = 1e-9;
    private static final String HEADER = "DREAMPLAY-TOUCH-LAYOUT";

    // ---------- value types (strict: construction rejects out-of-bounds) ----------

    public record Button(String id, String label, double x, double y,
                         double width, double height, double opacity) {
        public Button {
            requireId(id, "button id");
            label = requireText(label, "button label", MAX_LABEL_LEN);
            requireFinite(x, "x"); requireFinite(y, "y");
            requireFinite(width, "width"); requireFinite(height, "height");
            requireFinite(opacity, "opacity");
            if (x < 0.0 || x > 1.0) throw new IllegalArgumentException("x out of bounds: " + x);
            if (y < 0.0 || y > 1.0) throw new IllegalArgumentException("y out of bounds: " + y);
            if (width < MIN_BUTTON_SIZE || width > MAX_BUTTON_SIZE)
                throw new IllegalArgumentException("width out of bounds: " + width);
            if (height < MIN_BUTTON_SIZE || height > MAX_BUTTON_SIZE)
                throw new IllegalArgumentException("height out of bounds: " + height);
            if (x + width > 1.0 + EPS)
                throw new IllegalArgumentException("button extends past right edge: " + id);
            if (y + height > 1.0 + EPS)
                throw new IllegalArgumentException("button extends past bottom edge: " + id);
            if (opacity < MIN_OPACITY || opacity > MAX_OPACITY)
                throw new IllegalArgumentException("opacity out of bounds: " + opacity);
        }
    }

    public record Layout(String id, String gameId, String name, int version,
                         List<Button> buttons) {
        public Layout {
            requireId(id, "layout id");
            requireId(gameId, "game id");
            name = requireText(name, "layout name", MAX_NAME_LEN);
            if (version > CURRENT_VERSION)
                throw new IllegalArgumentException(
                    "unknown future layout version " + version + " refused (supported: "
                    + CURRENT_VERSION + ")");
            if (version < 1)
                throw new IllegalArgumentException("invalid layout version: " + version);
            if (buttons == null || buttons.isEmpty())
                throw new IllegalArgumentException("layout must have at least one button");
            if (buttons.size() > MAX_BUTTONS)
                throw new IllegalArgumentException(
                    "too many buttons: " + buttons.size() + " > " + MAX_BUTTONS);
            Set<String> seen = new HashSet<>();
            for (Button b : buttons) {
                if (b == null) throw new IllegalArgumentException("null button in layout");
                if (!seen.add(b.id().toLowerCase(Locale.ROOT)))
                    throw new IllegalArgumentException("duplicate button id: " + b.id());
            }
            buttons = List.copyOf(buttons);
        }

        public Button button(String buttonId) {
            for (Button b : buttons) if (b.id().equals(buttonId)) return b;
            throw new IllegalArgumentException("unknown button id: " + buttonId);
        }
        public boolean isDefault() { return DEFAULT_ID.equals(id); }
    }

    /** A validated import that has NOT been added or applied yet. */
    public record PendingImport(Layout layout) {
        public PendingImport {
            if (layout == null) throw new IllegalArgumentException("pending layout is null");
        }
    }

    // ---------- clamping editor factory (finite input clamped, never NaN) ----------

    /**
     * Editor path: size clamped to [MIN,MAX], position clamped so the whole
     * button stays on screen, opacity clamped to [0.10,1.0]. Non-finite
     * input is rejected, not clamped. Id/label are still validated strictly.
     */
    public static Button clampedButton(String id, String label, double x, double y,
                                       double width, double height, double opacity) {
        requireFinite(x, "x"); requireFinite(y, "y");
        requireFinite(width, "width"); requireFinite(height, "height");
        requireFinite(opacity, "opacity");
        double w = clamp(width, MIN_BUTTON_SIZE, MAX_BUTTON_SIZE);
        double h = clamp(height, MIN_BUTTON_SIZE, MAX_BUTTON_SIZE);
        double cx = clamp(x, 0.0, 1.0 - w);
        double cy = clamp(y, 0.0, 1.0 - h);
        double o = clamp(opacity, MIN_OPACITY, MAX_OPACITY);
        return new Button(id, label, cx, cy, w, h, o);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------- factory default ----------

    /** Immutable factory default; every button meets 48dp at a 360dp short edge. */
    public static Layout defaultLayout(String gameId) {
        requireId(gameId, "game id");
        double s = 0.14, o = 0.85;
        return new Layout(DEFAULT_ID, gameId, DEFAULT_NAME, CURRENT_VERSION, List.of(
            new Button("up", "Up", 0.14, 0.62, s, s, o),
            new Button("down", "Down", 0.14, 0.80, s, s, o),
            new Button("left", "Left", 0.00, 0.71, s, s, o),
            new Button("right", "Right", 0.28, 0.71, s, s, o),
            new Button("a", "A", 0.84, 0.71, s, s, o),
            new Button("b", "B", 0.68, 0.80, s, s, o),
            new Button("start", "Start", 0.36, 0.86, s, s, o),
            new Button("select", "Select", 0.52, 0.86, s, s, o)));
    }

    // ---------- rights ----------

    public static boolean canApply(Mode mode) { return mode != null; }
    public static boolean canEdit(Mode mode) { return mode == Mode.PRO; }

    private static void requireMode(Mode mode) {
        if (mode == null) throw new IllegalArgumentException("mode is null");
    }
    private static void requirePro(Mode mode, String action) {
        requireMode(mode);
        if (mode != Mode.PRO)
            throw new IllegalStateException(
                "Simple mode cannot " + action + "; Pro required (Simple: choose/apply/reset only)");
    }

    // ---------- warnings (advisory, never a silent rejection) ----------

    /** Buttons whose smaller side is below the 48dp accessibility minimum. */
    public static List<String> accessibilityWarnings(Layout layout, int shortEdgeDp) {
        if (layout == null) throw new IllegalArgumentException("layout is null");
        if (shortEdgeDp <= 0 || shortEdgeDp > 10000)
            throw new IllegalArgumentException("shortEdgeDp out of range: " + shortEdgeDp);
        List<String> out = new ArrayList<>();
        for (Button b : layout.buttons()) {
            double targetDp = Math.min(b.width(), b.height()) * shortEdgeDp;
            if (targetDp < MIN_TARGET_DP - EPS)
                out.add(String.format(Locale.ROOT,
                    "button '%s' target %.1fdp below %.0fdp accessibility minimum",
                    b.id(), targetDp, MIN_TARGET_DP));
        }
        return List.copyOf(out);
    }

    /** Accessibility warnings plus overlapping-button warnings. */
    public static List<String> layoutWarnings(Layout layout, int shortEdgeDp) {
        List<String> out = new ArrayList<>(accessibilityWarnings(layout, shortEdgeDp));
        List<Button> bs = layout.buttons();
        for (int i = 0; i < bs.size(); i++) {
            for (int j = i + 1; j < bs.size(); j++) {
                Button a = bs.get(i), b = bs.get(j);
                boolean overlap = a.x() < b.x() + b.width() - EPS
                    && b.x() < a.x() + a.width() - EPS
                    && a.y() < b.y() + b.height() - EPS
                    && b.y() < a.y() + a.height() - EPS;
                if (overlap)
                    out.add("buttons '" + a.id() + "' and '" + b.id() + "' overlap");
            }
        }
        return List.copyOf(out);
    }

    // ---------- export / import (validated data, size-capped, fail-closed) ----------

    public static String exportLayout(Layout layout) {
        if (layout == null) throw new IllegalArgumentException("layout is null");
        StringBuilder sb = new StringBuilder();
        sb.append(HEADER).append('\n');
        sb.append("version=").append(layout.version()).append('\n');
        sb.append("layoutId=").append(layout.id()).append('\n');
        sb.append("gameId=").append(layout.gameId()).append('\n');
        sb.append("name=").append(layout.name()).append('\n');
        sb.append("buttons=").append(layout.buttons().size()).append('\n');
        for (Button b : layout.buttons()) {
            sb.append("button=").append(b.id()).append('|').append(b.label())
              .append('|').append(Double.toString(b.x()))
              .append('|').append(Double.toString(b.y()))
              .append('|').append(Double.toString(b.width()))
              .append('|').append(Double.toString(b.height()))
              .append('|').append(Double.toString(b.opacity())).append('\n');
        }
        sb.append("end\n");
        String out = sb.toString();
        if (out.length() > MAX_IMPORT_CHARS
                || out.getBytes(StandardCharsets.UTF_8).length > MAX_EXPORT_BYTES)
            throw new IllegalStateException("export exceeds size cap");
        return out;
    }

    /**
     * Strict parser: exact header/order/keys, declared button count must
     * match, strict decimal numbers, out-of-bounds values rejected (import
     * never silently clamps), duplicate button ids rejected, unknown keys
     * (including credential-like fields) rejected, trailing content
     * rejected, unknown future versions refused. Any defect rejects the
     * whole layout; there is no partial import.
     */
    public static Layout parseImport(String data) {
        if (data == null) throw new IllegalArgumentException("import data is null");
        if (data.length() > MAX_IMPORT_CHARS)
            throw new IllegalArgumentException(
                "import oversized: " + data.length() + " chars > " + MAX_IMPORT_CHARS);
        if (data.isBlank()) throw new IllegalArgumentException("import data is empty");
        for (int i = 0; i < data.length(); i++) {
            char c = data.charAt(i);
            if ((c < 0x20 && c != '\n' && c != '\r') || c == 0x7F)
                throw new IllegalArgumentException("control character in import at " + i);
        }
        String norm = data.replace("\r\n", "\n");
        if (norm.indexOf('\r') >= 0)
            throw new IllegalArgumentException("bare carriage return in import");
        List<String> lines = new ArrayList<>(List.of(norm.split("\n", -1)));
        if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty())
            lines.remove(lines.size() - 1); // single trailing newline
        if (lines.size() < 8)
            throw new IllegalArgumentException("import too short: " + lines.size() + " lines");
        if (!HEADER.equals(lines.get(0)))
            throw new IllegalArgumentException("bad import header");
        if (!"end".equals(lines.get(lines.size() - 1)))
            throw new IllegalArgumentException("import missing end marker / trailing content");
        for (int i = 1; i < lines.size() - 1; i++)
            if ("end".equals(lines.get(i)))
                throw new IllegalArgumentException("content after end marker");

        int version = parseVersion(valueOf(lines.get(1), "version"));
        String layoutId = valueOf(lines.get(2), "layoutId");
        String gameId = valueOf(lines.get(3), "gameId");
        String name = valueOf(lines.get(4), "name");
        int declared = parseCount(valueOf(lines.get(5), "buttons"));
        int actual = lines.size() - 7;
        if (declared != actual)
            throw new IllegalArgumentException(
                "button count mismatch: declared " + declared + " actual " + actual);

        List<Button> buttons = new ArrayList<>();
        for (int i = 6; i < 6 + actual; i++) {
            String rest = valueOf(lines.get(i), "button");
            String[] f = rest.split("\\|", -1);
            if (f.length != 7)
                throw new IllegalArgumentException("malformed button line: " + (i + 1));
            buttons.add(new Button(f[0], f[1],
                parseDecimal(f[2], "x"), parseDecimal(f[3], "y"),
                parseDecimal(f[4], "width"), parseDecimal(f[5], "height"),
                parseDecimal(f[6], "opacity")));
        }
        return new Layout(layoutId, gameId, name, version, buttons);
    }

    private static String valueOf(String line, String key) {
        String prefix = key + "=";
        if (!line.startsWith(prefix))
            throw new IllegalArgumentException(
                "expected '" + prefix + "...' line, got: " + abbreviate(line));
        return line.substring(prefix.length());
    }

    private static String abbreviate(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40) + "...";
    }

    private static int parseVersion(String v) {
        int n = parseUnsigned(v, "version");
        if (n > CURRENT_VERSION)
            throw new IllegalArgumentException(
                "unknown future layout version " + n + " refused (supported: "
                + CURRENT_VERSION + "); no migration attempted");
        if (n < 1) throw new IllegalArgumentException("invalid layout version: " + n);
        return n;
    }

    private static int parseCount(String v) {
        int n = parseUnsigned(v, "buttons");
        if (n < 1 || n > MAX_BUTTONS)
            throw new IllegalArgumentException("button count out of range: " + n);
        return n;
    }

    private static int parseUnsigned(String v, String what) {
        if (v.isEmpty() || v.length() > 9)
            throw new IllegalArgumentException("malformed " + what + ": " + abbreviate(v));
        for (int i = 0; i < v.length(); i++)
            if (!Character.isDigit(v.charAt(i)))
                throw new IllegalArgumentException("malformed " + what + ": " + abbreviate(v));
        return Integer.parseInt(v);
    }

    private static double parseDecimal(String v, String what) {
        if (!isStrictDecimal(v))
            throw new IllegalArgumentException("malformed number for " + what + ": " + abbreviate(v));
        double d = Double.parseDouble(v);
        requireFinite(d, what);
        return d;
    }

    /** Decimal only: rejects NaN/Infinity/hex/suffix forms parseDouble allows. */
    private static boolean isStrictDecimal(String v) {
        int i = 0, n = v.length();
        if (n == 0) return false;
        if (v.charAt(i) == '-') { i++; if (i == n) return false; }
        int digits = 0;
        while (i < n && Character.isDigit(v.charAt(i))) { i++; digits++; }
        if (digits == 0) return false;
        if (i < n && v.charAt(i) == '.') {
            i++; int frac = 0;
            while (i < n && Character.isDigit(v.charAt(i))) { i++; frac++; }
            if (frac == 0) return false;
        }
        if (i < n && (v.charAt(i) == 'e' || v.charAt(i) == 'E')) {
            i++;
            if (i < n && (v.charAt(i) == '-' || v.charAt(i) == '+')) i++;
            int exp = 0;
            while (i < n && Character.isDigit(v.charAt(i))) { i++; exp++; }
            if (exp == 0) return false;
        }
        return i == n;
    }

    // ---------- validation helpers ----------

    private static void requireFinite(double v, String what) {
        if (!Double.isFinite(v))
            throw new IllegalArgumentException(what + " must be finite: " + v);
    }

    private static void requireId(String id, String what) {
        if (id == null || id.isEmpty() || id.length() > MAX_ID_LEN)
            throw new IllegalArgumentException(what + " missing or too long");
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = Character.isLetterOrDigit(c) && c < 128
                || (i > 0 && (c == '.' || c == '_' || c == '-'));
            if (!ok) throw new IllegalArgumentException(what + " has illegal character: " + id);
        }
    }

    private static String requireText(String v, String what, int maxLen) {
        if (v == null) throw new IllegalArgumentException(what + " is null");
        String t = v.trim();
        if (t.isEmpty() || t.length() > maxLen)
            throw new IllegalArgumentException(what + " blank or longer than " + maxLen);
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '|')
                throw new IllegalArgumentException(what + " contains illegal character");
        }
        return t;
    }

    // ---------- per-game store ----------

    /**
     * In-memory per-game layout library. Every game always has the factory
     * default; it cannot be edited, renamed, deleted or overwritten by an
     * import, so reset-to-default can never be lost. Mutations validate
     * fully before changing state (fail-closed: a rejected call changes
     * nothing). Synchronized; safe for UI + background callers.
     */
    public static final class LayoutStore {
        private final Map<String, Map<String, Layout>> byGame = new HashMap<>();
        private final Map<String, String> activeByGame = new HashMap<>();

        private Map<String, Layout> ensureGame(String gameId) {
            requireId(gameId, "game id");
            Map<String, Layout> layouts = byGame.get(gameId);
            if (layouts == null) {
                layouts = new HashMap<>();
                layouts.put(DEFAULT_ID, defaultLayout(gameId));
                byGame.put(gameId, layouts);
                activeByGame.put(gameId, DEFAULT_ID);
            }
            return layouts;
        }

        public synchronized List<Layout> listLayouts(String gameId) {
            List<Layout> out = new ArrayList<>(ensureGame(gameId).values());
            out.sort(Comparator
                .comparing((Layout l) -> !l.isDefault())
                .thenComparing(Layout::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Layout::id));
            return List.copyOf(out);
        }

        public synchronized int layoutCount(String gameId) {
            return ensureGame(gameId).size();
        }

        public synchronized Layout getLayout(String gameId, String layoutId) {
            requireId(layoutId, "layout id");
            Layout l = ensureGame(gameId).get(layoutId);
            if (l == null) throw new IllegalArgumentException("unknown layout id: " + layoutId);
            return l;
        }

        public synchronized Layout activeLayout(String gameId) {
            Map<String, Layout> layouts = ensureGame(gameId);
            return layouts.get(activeByGame.get(gameId));
        }

        /** Simple and Pro: choose/apply an existing layout. */
        public synchronized Layout applyLayout(String gameId, String layoutId, Mode mode) {
            requireMode(mode);
            Layout l = getLayout(gameId, layoutId);
            activeByGame.put(gameId, layoutId);
            return l;
        }

        /** Always available, both modes, even for a never-seen game. */
        public synchronized Layout resetToDefault(String gameId, Mode mode) {
            requireMode(mode);
            Map<String, Layout> layouts = ensureGame(gameId);
            Layout def = defaultLayout(gameId);
            layouts.put(DEFAULT_ID, def);
            activeByGame.put(gameId, DEFAULT_ID);
            return def;
        }

        /** Pro only. Adds a layout WITHOUT applying it. */
        public synchronized Layout saveLayout(Layout layout, Mode mode) {
            requirePro(mode, "create layouts");
            if (layout == null) throw new IllegalArgumentException("layout is null");
            checkAddable(layout);
            ensureGame(layout.gameId()).put(layout.id(), layout);
            return layout;
        }

        /** Pro only. Copies an existing layout under a new id/name; not applied. */
        public synchronized Layout duplicateLayout(String gameId, String sourceId,
                                                   String newId, String newName, Mode mode) {
            requirePro(mode, "duplicate layouts");
            Layout src = getLayout(gameId, sourceId);
            Layout copy = new Layout(newId, gameId, newName, CURRENT_VERSION, src.buttons());
            checkAddable(copy);
            ensureGame(gameId).put(copy.id(), copy);
            return copy;
        }

        /** Pro only; the default cannot be renamed. */
        public synchronized Layout renameLayout(String gameId, String layoutId,
                                                String newName, Mode mode) {
            requirePro(mode, "rename layouts");
            Layout cur = getLayout(gameId, layoutId);
            if (cur.isDefault())
                throw new IllegalStateException("default layout is immutable; duplicate it to customise");
            Layout renamed = new Layout(cur.id(), gameId, newName, cur.version(), cur.buttons());
            for (Layout l : ensureGame(gameId).values())
                if (!l.id().equals(layoutId) && l.name().equalsIgnoreCase(renamed.name()))
                    throw new IllegalArgumentException("duplicate layout name: " + renamed.name());
            ensureGame(gameId).put(layoutId, renamed);
            return renamed;
        }

        /**
         * Pro only; values are clamped to safe bounds. The default is
         * immutable (duplicate it first), so reset always restores factory
         * positions. Editing the active layout takes effect immediately;
         * editing another layout does not switch to it.
         */
        public synchronized Layout editButton(String gameId, String layoutId, String buttonId,
                                              double x, double y, double width, double height,
                                              double opacity, Mode mode) {
            requirePro(mode, "edit layouts");
            Layout cur = getLayout(gameId, layoutId);
            if (cur.isDefault())
                throw new IllegalStateException("default layout is immutable; duplicate it to customise");
            Button old = cur.button(buttonId);
            Button edited = clampedButton(old.id(), old.label(), x, y, width, height, opacity);
            List<Button> next = new ArrayList<>();
            for (Button b : cur.buttons()) next.add(b.id().equals(buttonId) ? edited : b);
            Layout updated = new Layout(cur.id(), gameId, cur.name(), cur.version(), next);
            ensureGame(gameId).put(layoutId, updated);
            return updated;
        }

        public synchronized Layout moveButton(String gameId, String layoutId, String buttonId,
                                              double x, double y, Mode mode) {
            Button b = getLayout(gameId, layoutId).button(buttonId);
            return editButton(gameId, layoutId, buttonId, x, y,
                b.width(), b.height(), b.opacity(), mode);
        }

        public synchronized Layout resizeButton(String gameId, String layoutId, String buttonId,
                                                double width, double height, Mode mode) {
            Button b = getLayout(gameId, layoutId).button(buttonId);
            return editButton(gameId, layoutId, buttonId, b.x(), b.y(),
                width, height, b.opacity(), mode);
        }

        public synchronized Layout setButtonOpacity(String gameId, String layoutId,
                                                    String buttonId, double opacity, Mode mode) {
            Button b = getLayout(gameId, layoutId).button(buttonId);
            return editButton(gameId, layoutId, buttonId, b.x(), b.y(),
                b.width(), b.height(), opacity, mode);
        }

        /** Pro only; default cannot be deleted; deleting active resets to default. */
        public synchronized boolean deleteLayout(String gameId, String layoutId, Mode mode) {
            requirePro(mode, "delete layouts");
            Layout cur = getLayout(gameId, layoutId);
            if (cur.isDefault())
                throw new IllegalStateException("default layout cannot be deleted");
            ensureGame(gameId).remove(layoutId);
            if (layoutId.equals(activeByGame.get(gameId)))
                activeByGame.put(gameId, DEFAULT_ID);
            return true;
        }

        /** Read-only: both modes may export an existing layout. */
        public synchronized String exportLayout(String gameId, String layoutId, Mode mode) {
            requireMode(mode);
            return TouchOverlayLayoutModel.exportLayout(getLayout(gameId, layoutId));
        }

        /**
         * Pro only. Validates import data and stages it WITHOUT adding or
         * applying anything; the store is unchanged by this call.
         */
        public synchronized PendingImport stageImport(String data, Mode mode) {
            requirePro(mode, "import layouts");
            return new PendingImport(parseImport(data));
        }

        /**
         * Adds and applies a staged import ONLY when userConfirmed is true.
         * Unconfirmed, Simple-mode, duplicate-id/name, reserved-default and
         * over-cap confirms all fail with the store unchanged.
         */
        public synchronized Layout confirmImport(PendingImport pending,
                                                 boolean userConfirmed, Mode mode) {
            requirePro(mode, "import layouts");
            if (pending == null) throw new IllegalArgumentException("pending import is null");
            if (!userConfirmed)
                throw new IllegalStateException(
                    "explicit user confirmation required before applying an imported layout");
            Layout layout = pending.layout();
            checkAddable(layout);
            ensureGame(layout.gameId()).put(layout.id(), layout);
            activeByGame.put(layout.gameId(), layout.id());
            return layout;
        }

        private void checkAddable(Layout layout) {
            if (layout.isDefault())
                throw new IllegalArgumentException(
                    "layout id '" + DEFAULT_ID + "' is reserved for the factory default");
            Map<String, Layout> layouts = ensureGame(layout.gameId());
            if (layouts.containsKey(layout.id()))
                throw new IllegalArgumentException("duplicate layout id: " + layout.id());
            for (Layout l : layouts.values())
                if (l.name().equalsIgnoreCase(layout.name()))
                    throw new IllegalArgumentException("duplicate layout name: " + layout.name());
            if (layouts.size() >= MAX_LAYOUTS_PER_GAME)
                throw new IllegalArgumentException(
                    "layout cap reached for game " + layout.gameId()
                    + ": " + MAX_LAYOUTS_PER_GAME);
        }
    }
}
