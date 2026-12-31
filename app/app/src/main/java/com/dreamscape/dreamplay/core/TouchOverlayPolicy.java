package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Technique 9: smart per-game touch controls. RetroTouch (MIT) is the
 * first implementation candidate for the overlay library; libretro
 * common-overlays (CC-BY-4.0) supplies asset/format ideas. Neither is
 * vendored yet: RetroTouch is a young beta needing hash pin + source
 * review + A74 multi-touch measurement over the Wine surface
 * (NOT TESTED), and overlay assets need per-file licence/attribution
 * checks with generic artwork only (no platform trademark skins).
 *
 * <p>This policy layer validates layouts before any renderer sees them:
 * RetroTouch limits (max 16 buttons, multiple sticks, FPS look area),
 * on-screen bounds, overlap warnings, gamepad-present behaviour, and
 * CC-BY attribution requirements.
 */
public final class TouchOverlayPolicy {
    private TouchOverlayPolicy() {}

    public static final int MAX_BUTTONS = 16;
    public static final int MAX_STICKS = 2;

    public enum ControlKind { BUTTON, STICK, DPAD, FPS_LOOK_AREA }

    /** x/y/width/height are fractions of the screen (0..1). */
    public record Control(String id, ControlKind kind, double x, double y,
                          double width, double height, String label) {
        public Control {
            if (id == null || !id.matches("[a-z0-9][a-z0-9._-]{0,63}"))
                throw new IllegalArgumentException("Invalid control id: " + id);
            Objects.requireNonNull(kind, "kind");
            if (!(x >= 0 && x <= 1) || !(y >= 0 && y <= 1)
                    || !(width > 0 && width <= 1) || !(height > 0 && height <= 1))
                throw new IllegalArgumentException("control geometry out of screen: " + id);
            if (x + width > 1.0001 || y + height > 1.0001)
                throw new IllegalArgumentException("control extends past screen edge: " + id);
            validateLabel(label);
        }
        boolean overlaps(Control other) {
            return x < other.x + other.width && other.x < x + width
                    && y < other.y + other.height && other.y < y + height;
        }
    }

    private static final List<String> TRADEMARK_MARKERS = List.of(
            "playstation", "ps5", "ps4", "xbox", "nintendo", "switch pro", "dualsense");

    /** No platform trademark skins/labels in overlays. */
    public static String validateLabel(String label) {
        if (label == null) return "";
        String low = label.toLowerCase(Locale.ROOT);
        for (String marker : TRADEMARK_MARKERS)
            if (low.contains(marker))
                throw new IllegalArgumentException(
                        "overlay label/skin must stay generic; trademark marker refused: " + marker);
        return label.trim();
    }

    public record Layout(String gameId, List<Control> controls, List<String> warnings) {
        public Layout {
            controls = List.copyOf(controls);
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * Validate a per-game layout. Hard violations throw; overlaps and
     * crowded layouts produce warnings the editor shows.
     */
    public static Layout validateLayout(String gameId, List<Control> controls) {
        if (gameId == null || !gameId.matches("[a-z0-9][a-z0-9._-]{0,63}"))
            throw new IllegalArgumentException("Invalid game id: " + gameId);
        Objects.requireNonNull(controls, "controls");
        long buttons = controls.stream().filter(c -> c.kind() == ControlKind.BUTTON).count();
        long sticks = controls.stream().filter(c -> c.kind() == ControlKind.STICK).count();
        long lookAreas = controls.stream().filter(c -> c.kind() == ControlKind.FPS_LOOK_AREA).count();
        if (buttons > MAX_BUTTONS)
            throw new IllegalArgumentException("at most " + MAX_BUTTONS + " touch buttons (RetroTouch limit)");
        if (sticks > MAX_STICKS)
            throw new IllegalArgumentException("at most " + MAX_STICKS + " virtual sticks");
        if (lookAreas > 1)
            throw new IllegalArgumentException("at most one FPS look area");
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < controls.size(); i++)
            for (int j = i + 1; j < controls.size(); j++)
                if (controls.get(i).overlaps(controls.get(j)))
                    warnings.add("controls overlap: " + controls.get(i).id()
                            + " / " + controls.get(j).id());
        if (controls.size() > 12)
            warnings.add("crowded layout (" + controls.size()
                    + " controls); consider hiding rarely used buttons");
        return new Layout(gameId, controls, warnings);
    }

    /** A real gamepad hides the touch overlay unless the user forces it on. */
    public static boolean overlayVisible(boolean gamepadConnected, boolean userForcedOn,
                                         boolean userForcedOff) {
        if (userForcedOff) return false;
        if (userForcedOn) return true;
        return !gamepadConnected;
    }

    /** CC-BY-4.0 asset gate: attribution + change notice are mandatory. */
    public record OverlayAsset(String fileName, String licence, String attribution,
                               boolean modified) {
        public OverlayAsset {
            if (fileName == null || fileName.isBlank())
                throw new IllegalArgumentException("asset file name required");
            validateLabel(fileName);
            if (licence == null || !licence.equals("CC-BY-4.0"))
                throw new IllegalArgumentException(
                        "only CC-BY-4.0 overlay assets are accepted, got: " + licence);
            if (attribution == null || attribution.isBlank())
                throw new IllegalArgumentException(
                        "CC-BY-4.0 asset needs attribution text: " + fileName);
        }
        public String noticeLine() {
            return fileName + " - " + attribution + " (CC-BY-4.0)"
                    + (modified ? "; modified by DreamPlay" : "");
        }
    }
}
