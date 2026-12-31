package com.dreamscape.dreamplay.core;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Gamepad deadzone/calibration profile model. See SPEC.md. Staging JVM only. */
public final class GamepadCalibration {
    private GamepadCalibration() {}

    public enum Curve { LINEAR, SENSITIVE, PRECISE }
    public enum Preset { DEFAULT, SENSITIVE, PRECISE }
    public enum WizardState { IDLE, SAMPLING, REVIEW, SAVED, DISCARDED }

    static void requireFinite(double v, String name) {
        if (!Double.isFinite(v)) throw new IllegalArgumentException(name + " must be finite: " + v);
    }
    static void requireRange(double v, double lo, double hi, String name) {
        requireFinite(v, name);
        if (v < lo || v > hi) throw new IllegalArgumentException(name + " out of [" + lo + "," + hi + "]: " + v);
    }
    static String requireControllerId(String id) {
        if (id == null || id.isEmpty() || id.length() > 64)
            throw new IllegalArgumentException("controllerId length 1..64 required");
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-';
            if (!ok) throw new IllegalArgumentException("controllerId bad char: " + c);
        }
        return id;
    }
    static double clamp(double v, double lo, double hi) {
        if (Double.isNaN(v)) return 0.0;
        return Math.max(lo, Math.min(hi, v));
    }

    public static final class Stick {
        public final double inner, outer;
        public final boolean invertX, invertY;
        public Stick(double inner, double outer, boolean invertX, boolean invertY) {
            requireRange(inner, 0.0, 0.50, "innerDeadzone");
            requireRange(outer, 0.50, 1.00, "outerDeadzone");
            if (!(outer > inner)) throw new IllegalArgumentException("outerDeadzone must be > innerDeadzone");
            this.inner = inner; this.outer = outer; this.invertX = invertX; this.invertY = invertY;
        }
        double shapeAxis(double v, boolean invert, Curve curve) {
            double x = clamp(v, -1.0, 1.0);
            if (invert) x = -x;
            double a = Math.abs(x);
            if (a <= inner) return 0.0;
            double mag = a >= outer ? 1.0 : (a - inner) / (outer - inner);
            double curved = switch (curve) {
                case LINEAR -> mag;
                case SENSITIVE -> Math.sqrt(mag);
                case PRECISE -> mag * mag;
            };
            return Math.signum(x) * curved;
        }
        public double shapeX(double v, Curve c) { return shapeAxis(v, invertX, c); }
        public double shapeY(double v, Curve c) { return shapeAxis(v, invertY, c); }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Stick s)) return false;
            return Double.compare(inner, s.inner) == 0 && Double.compare(outer, s.outer) == 0
                    && invertX == s.invertX && invertY == s.invertY;
        }
        @Override public int hashCode() { return java.util.Objects.hash(inner, outer, invertX, invertY); }
    }

    public static final class Profile {
        public final String controllerId;
        public final Stick leftStick, rightStick;
        public final double leftTrigger, rightTrigger;
        public final Curve curve;
        public Profile(String controllerId, Stick leftStick, Stick rightStick,
                       double leftTrigger, double rightTrigger, Curve curve) {
            this.controllerId = requireControllerId(controllerId);
            if (leftStick == null || rightStick == null) throw new IllegalArgumentException("sticks required");
            requireRange(leftTrigger, 0.0, 0.90, "leftTriggerThreshold");
            requireRange(rightTrigger, 0.0, 0.90, "rightTriggerThreshold");
            if (curve == null) throw new IllegalArgumentException("curve required");
            this.leftStick = leftStick; this.rightStick = rightStick;
            this.leftTrigger = leftTrigger; this.rightTrigger = rightTrigger; this.curve = curve;
        }
        public static Profile preset(String controllerId, Preset p) {
            if (p == null) throw new IllegalArgumentException("preset required");
            return switch (p) {
                case DEFAULT -> new Profile(controllerId, new Stick(.12, .95, false, false),
                        new Stick(.12, .95, false, false), .10, .10, Curve.LINEAR);
                case SENSITIVE -> new Profile(controllerId, new Stick(.05, .85, false, false),
                        new Stick(.05, .85, false, false), .05, .05, Curve.SENSITIVE);
                case PRECISE -> new Profile(controllerId, new Stick(.20, 1.0, false, false),
                        new Stick(.20, 1.0, false, false), .20, .20, Curve.PRECISE);
            };
        }
        public double shapeTrigger(double v, boolean left) {
            double t = left ? leftTrigger : rightTrigger;
            double x = clamp(v, 0.0, 1.0);
            return x <= t ? 0.0 : (x - t) / (1.0 - t);
        }
        public boolean triggerPressed(double v, boolean left) {
            return clamp(v, 0.0, 1.0) > (left ? leftTrigger : rightTrigger);
        }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Profile p)) return false;
            return controllerId.equals(p.controllerId) && leftStick.equals(p.leftStick)
                    && rightStick.equals(p.rightStick) && Double.compare(leftTrigger, p.leftTrigger) == 0
                    && Double.compare(rightTrigger, p.rightTrigger) == 0 && curve == p.curve;
        }
        @Override public int hashCode() {
            return java.util.Objects.hash(controllerId, leftStick, rightStick, leftTrigger, rightTrigger, curve);
        }
    }

    public static final class Store {
        public static final int MAX_CONTROLLERS = 16;
        private final Map<String, Profile> byId = new HashMap<>();
        public Profile get(String controllerId) {
            requireControllerId(controllerId);
            Profile p = byId.get(controllerId);
            return p != null ? p : Profile.preset(controllerId, Preset.DEFAULT);
        }
        public boolean isStored(String controllerId) { return byId.containsKey(controllerId); }
        public int size() { return byId.size(); }
        public void put(Profile p) {
            if (p == null) throw new IllegalArgumentException("profile required");
            if (!byId.containsKey(p.controllerId) && byId.size() >= MAX_CONTROLLERS)
                throw new IllegalStateException("controller cap " + MAX_CONTROLLERS + " reached");
            byId.put(p.controllerId, p);
        }
        public void reset(String controllerId) { put(Profile.preset(controllerId, Preset.DEFAULT)); }
    }

    /** Simple mode: preset choices + reset only. No numeric setters by design. */
    public static final class SimpleControls {
        private final Store store;
        public SimpleControls(Store store) { if (store == null) throw new IllegalArgumentException("store"); this.store = store; }
        public void applyPreset(String controllerId, Preset p) { store.put(Profile.preset(controllerId, p)); }
        public void reset(String controllerId) { store.reset(controllerId); }
        public Profile current(String controllerId) { return store.get(controllerId); }
    }

    /** Pro mode: numeric draft, atomic validated commit. */
    public static final class ProEditor {
        private final Store store;
        private final String controllerId;
        public double leftInner, leftOuter, rightInner, rightOuter, leftTrigger, rightTrigger;
        public boolean leftInvertX, leftInvertY, rightInvertX, rightInvertY;
        public Curve curve;
        public ProEditor(Store store, String controllerId) {
            if (store == null) throw new IllegalArgumentException("store");
            this.store = store; this.controllerId = requireControllerId(controllerId);
            Profile p = store.get(controllerId);
            leftInner = p.leftStick.inner; leftOuter = p.leftStick.outer;
            leftInvertX = p.leftStick.invertX; leftInvertY = p.leftStick.invertY;
            rightInner = p.rightStick.inner; rightOuter = p.rightStick.outer;
            rightInvertX = p.rightStick.invertX; rightInvertY = p.rightStick.invertY;
            leftTrigger = p.leftTrigger; rightTrigger = p.rightTrigger; curve = p.curve;
        }
        /** Validates whole draft first; on failure the store is untouched. */
        public Profile commit() {
            Profile p = new Profile(controllerId,
                    new Stick(leftInner, leftOuter, leftInvertX, leftInvertY),
                    new Stick(rightInner, rightOuter, rightInvertX, rightInvertY),
                    leftTrigger, rightTrigger, curve);
            store.put(p);
            return p;
        }
    }

    // ---- Import / export ----
    public static final int MAX_IMPORT_BYTES = 4096;
    private static final Set<String> KEYS = Set.of("version", "controllerId",
            "leftInner", "leftOuter", "leftInvertX", "leftInvertY",
            "rightInner", "rightOuter", "rightInvertX", "rightInvertY",
            "leftTrigger", "rightTrigger", "curve");

    public static String exportProfile(Profile p) {
        if (p == null) throw new IllegalArgumentException("profile required");
        StringBuilder b = new StringBuilder();
        b.append("version=1\n");
        b.append("controllerId=").append(p.controllerId).append('\n');
        b.append("leftInner=").append(p.leftStick.inner).append('\n');
        b.append("leftOuter=").append(p.leftStick.outer).append('\n');
        b.append("leftInvertX=").append(p.leftStick.invertX).append('\n');
        b.append("leftInvertY=").append(p.leftStick.invertY).append('\n');
        b.append("rightInner=").append(p.rightStick.inner).append('\n');
        b.append("rightOuter=").append(p.rightStick.outer).append('\n');
        b.append("rightInvertX=").append(p.rightStick.invertX).append('\n');
        b.append("rightInvertY=").append(p.rightStick.invertY).append('\n');
        b.append("leftTrigger=").append(p.leftTrigger).append('\n');
        b.append("rightTrigger=").append(p.rightTrigger).append('\n');
        b.append("curve=").append(p.curve.name()).append('\n');
        return b.toString();
    }

    public static final class PendingImport {
        public final Profile profile;
        private boolean consumed;
        private PendingImport(Profile p) { this.profile = p; }
        public boolean isConsumed() { return consumed; }
    }

    /** Parses+validates only. Never touches any store; explicit confirm required. */
    public static PendingImport importProfile(String text) {
        if (text == null) throw new IllegalArgumentException("import text required");
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_IMPORT_BYTES)
            throw new IllegalArgumentException("import exceeds " + MAX_IMPORT_BYTES + " bytes");
        String[] lines = text.split("\n", -1);
        List<String> kept = new ArrayList<>();
        for (String l : lines) { String t = l.strip(); if (!t.isEmpty()) kept.add(t); }
        if (kept.isEmpty() || kept.size() > 32) throw new IllegalArgumentException("import line count");
        Map<String, String> kv = new HashMap<>();
        for (String line : kept) {
            if (line.length() > 128) throw new IllegalArgumentException("import line too long");
            int eq = line.indexOf('=');
            if (eq <= 0) throw new IllegalArgumentException("bad import line: " + line);
            String k = line.substring(0, eq), v = line.substring(eq + 1);
            if (!KEYS.contains(k)) throw new IllegalArgumentException("unknown import key: " + k);
            if (kv.put(k, v) != null) throw new IllegalArgumentException("duplicate import key: " + k);
        }
        if (!kv.keySet().equals(KEYS)) throw new IllegalArgumentException("missing import keys");
        if (!"1".equals(kv.get("version")))
            throw new IllegalArgumentException("unknown profile version refused: " + kv.get("version"));
        Profile p = new Profile(kv.get("controllerId"),
                new Stick(num(kv, "leftInner"), num(kv, "leftOuter"), bool(kv, "leftInvertX"), bool(kv, "leftInvertY")),
                new Stick(num(kv, "rightInner"), num(kv, "rightOuter"), bool(kv, "rightInvertX"), bool(kv, "rightInvertY")),
                num(kv, "leftTrigger"), num(kv, "rightTrigger"), curve(kv.get("curve")));
        return new PendingImport(p);
    }
    private static double num(Map<String, String> kv, String k) {
        try { return Double.parseDouble(kv.get(k)); }
        catch (RuntimeException e) { throw new IllegalArgumentException("bad number " + k + ": " + kv.get(k)); }
    }
    private static boolean bool(Map<String, String> kv, String k) {
        String v = kv.get(k);
        if ("true".equals(v)) return true;
        if ("false".equals(v)) return false;
        throw new IllegalArgumentException("bad boolean " + k + ": " + v);
    }
    private static Curve curve(String v) {
        try { return Curve.valueOf(v); }
        catch (RuntimeException e) { throw new IllegalArgumentException("unknown curve: " + v); }
    }
    public static void confirmPending(Store store, PendingImport pending) {
        if (store == null || pending == null) throw new IllegalArgumentException("store/pending required");
        if (pending.consumed) throw new IllegalStateException("pending import already consumed");
        store.put(pending.profile);
        pending.consumed = true;
    }
    public static void discardPending(PendingImport pending) {
        if (pending == null) throw new IllegalArgumentException("pending required");
        if (pending.consumed) throw new IllegalStateException("pending import already consumed");
        pending.consumed = true;
    }

    // ---- Calibration wizard ----
    public static final class Wizard {
        public static final int MAX_SAMPLES = 10000;
        private final Store store;
        private final String controllerId;
        private WizardState state = WizardState.IDLE;
        private double maxResting;
        private int samples;
        private Profile reviewed;
        public Wizard(Store store, String controllerId) {
            if (store == null) throw new IllegalArgumentException("store");
            this.store = store; this.controllerId = requireControllerId(controllerId);
        }
        public WizardState state() { return state; }
        public int sampleCount() { return samples; }
        public Profile reviewedProfile() {
            if (state != WizardState.REVIEW) throw new IllegalStateException("no reviewed profile in " + state);
            return reviewed;
        }
        public void start() {
            if (state == WizardState.SAMPLING || state == WizardState.REVIEW)
                throw new IllegalStateException("cannot start from " + state);
            maxResting = 0; samples = 0; reviewed = null; state = WizardState.SAMPLING;
        }
        public void addSample(double x, double y) {
            if (state != WizardState.SAMPLING) throw new IllegalStateException("addSample in " + state);
            requireFinite(x, "sampleX"); requireFinite(y, "sampleY");
            if (samples >= MAX_SAMPLES) throw new IllegalStateException("sample cap reached");
            double mag = Math.hypot(clamp(x, -1, 1), clamp(y, -1, 1));
            if (mag > maxResting) maxResting = mag;
            samples++;
        }
        public Profile finishSampling() {
            if (state != WizardState.SAMPLING) throw new IllegalStateException("finishSampling in " + state);
            if (samples < 1) throw new IllegalStateException("no samples yet");
            Profile base = store.get(controllerId);
            double inner = Math.min(0.50, maxResting + 0.02);
            double outer = Math.max(base.leftStick.outer, Math.min(1.0, inner + 0.05));
            if (!(outer > inner)) outer = 1.0; // inner<=0.50 so 1.0 always valid
            Stick left = new Stick(inner, outer, base.leftStick.invertX, base.leftStick.invertY);
            reviewed = new Profile(controllerId, left, base.rightStick,
                    base.leftTrigger, base.rightTrigger, base.curve);
            state = WizardState.REVIEW;
            return reviewed;
        }
        public void save() {
            if (state != WizardState.REVIEW) throw new IllegalStateException("save in " + state);
            store.put(reviewed);
            state = WizardState.SAVED;
        }
        /** Always safe: never writes the store, no partial save. */
        public void cancel() {
            if (state == WizardState.SAMPLING || state == WizardState.REVIEW) {
                reviewed = null; state = WizardState.DISCARDED;
            }
        }
    }
}
