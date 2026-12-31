package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;

import com.dreamscape.dreamplay.core.TouchOverlayLayoutModel.Button;
import com.dreamscape.dreamplay.core.TouchOverlayLayoutModel.Layout;
import com.dreamscape.dreamplay.core.TouchOverlayLayoutModel.LayoutStore;
import com.dreamscape.dreamplay.core.TouchOverlayLayoutModel.Mode;
import com.dreamscape.dreamplay.core.TouchOverlayLayoutModel.PendingImport;

/**
 * Self-contained harness (no JUnit). Checks marked plant: target a specific
 * mutant (auto-apply, Simple-edit, future-version accept, duplicate accept,
 * oversize accept, clamp removal, opacity-floor removal, reset removal,
 * default-overwrite) and must fail if that mutant is introduced.
 */
public final class TouchOverlayLayoutModelTest {
    private static int checks = 0, failures = 0, plants = 0;

    private static void check(boolean cond, String name) {
        checks++;
        if (!cond) { failures++; System.out.println("FAIL: " + name); }
    }
    private static void plant(boolean cond, String name) {
        plants++;
        check(cond, "plant: " + name);
    }
    private static void expectThrows(Class<? extends Throwable> type, Runnable r, String name) {
        checks++;
        try {
            r.run();
            failures++; System.out.println("FAIL (no throw): " + name);
        } catch (Throwable t) {
            if (!type.isInstance(t)) {
                failures++;
                System.out.println("FAIL (wrong throw " + t + "): " + name);
            }
        }
    }
    private static void plantThrows(Class<? extends Throwable> type, Runnable r, String name) {
        plants++;
        expectThrows(type, r, "plant: " + name);
    }
    private static boolean close(double a, double b) { return Math.abs(a - b) < 1e-9; }

    private static Layout arena() {
        return new Layout("arena", "game-1", "Arena", 1, List.of(
            new Button("jump", "Jump", 0.80, 0.70, 0.14, 0.14, 0.90),
            new Button("fire", "Fire", 0.62, 0.82, 0.14, 0.14, 0.75)));
    }

    public static void main(String[] args) {
        // ---- defaults, bounds, clamping ----
        Layout def = TouchOverlayLayoutModel.defaultLayout("game-1");
        check(def.isDefault() && def.buttons().size() == 8, "default has 8 buttons");
        check(TouchOverlayLayoutModel.accessibilityWarnings(def, 360).isEmpty(),
            "default meets 48dp at 360dp short edge");
        check(!TouchOverlayLayoutModel.accessibilityWarnings(def, 320).isEmpty(),
            "default warns below 48dp at 320dp short edge");
        check(TouchOverlayLayoutModel.layoutWarnings(def, 360).isEmpty(),
            "default has no overlap/a11y warnings at 360dp");
        expectThrows(IllegalArgumentException.class,
            () -> TouchOverlayLayoutModel.defaultLayout("bad game!"), "bad game id rejected");
        expectThrows(IllegalArgumentException.class,
            () -> TouchOverlayLayoutModel.accessibilityWarnings(def, 0), "shortEdgeDp 0 rejected");

        Button clamped = TouchOverlayLayoutModel.clampedButton(
            "b1", "B1", 5.0, -3.0, 9.0, 0.001, 0.0);
        plant(close(clamped.width(), TouchOverlayLayoutModel.MAX_BUTTON_SIZE)
            && close(clamped.height(), TouchOverlayLayoutModel.MIN_BUTTON_SIZE),
            "size clamped to [min,max] (clamp-removal mutant)");
        plant(close(clamped.x(), 1.0 - clamped.width()) && close(clamped.y(), 0.0),
            "position clamped fully on screen (clamp-removal mutant)");
        plant(close(clamped.opacity(), TouchOverlayLayoutModel.MIN_OPACITY),
            "opacity floor 0.10, never invisible (opacity-floor mutant)");
        Button clamped2 = TouchOverlayLayoutModel.clampedButton(
            "b1", "B1", 0.5, 0.5, 0.14, 0.14, 7.0);
        check(close(clamped2.opacity(), 1.0), "opacity clamped to 1.0");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.clampedButton("b1", "B1", Double.NaN, 0, 0.14, 0.14, 0.5),
            "NaN position rejected, not clamped");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.clampedButton("b1", "B1", 0, 0, 0.14, 0.14,
                Double.POSITIVE_INFINITY), "infinite opacity rejected");

        // strict construction (import path): out-of-bounds rejected, not clamped
        expectThrows(IllegalArgumentException.class, () ->
            new Button("b1", "B1", 0.95, 0.5, 0.14, 0.14, 0.5), "button past right edge rejected");
        expectThrows(IllegalArgumentException.class, () ->
            new Button("b1", "B1", 0.5, 0.5, 0.14, 0.14, 0.05), "opacity below floor rejected");
        expectThrows(IllegalArgumentException.class, () ->
            new Button("b1", "Bad|Label", 0.5, 0.5, 0.14, 0.14, 0.5), "delimiter in label rejected");
        expectThrows(IllegalArgumentException.class, () ->
            new Layout("x", "game-1", "  ", 1, arena().buttons()), "blank layout name rejected");
        expectThrows(IllegalArgumentException.class, () ->
            new Layout("x", "game-1", "X", 1, List.of()), "empty layout rejected");
        plantThrows(IllegalArgumentException.class, () ->
            new Layout("x", "game-1", "X", 1, List.of(
                new Button("a", "A", 0.1, 0.1, 0.14, 0.14, 0.5),
                new Button("A", "A2", 0.3, 0.1, 0.14, 0.14, 0.5))),
            "duplicate button id (case-insensitive) rejected (duplicate-accept mutant)");
        List<Button> many = new ArrayList<>();
        for (int i = 0; i < TouchOverlayLayoutModel.MAX_BUTTONS + 1; i++)
            many.add(new Button("b" + i, "B" + i, 0.0, 0.0, 0.02, 0.02, 0.5));
        expectThrows(IllegalArgumentException.class, () ->
            new Layout("x", "game-1", "X", 1, many), "button cap enforced in constructor");
        plantThrows(IllegalArgumentException.class, () ->
            new Layout("x", "game-1", "X", TouchOverlayLayoutModel.CURRENT_VERSION + 1,
                arena().buttons()),
            "future version refused in constructor (future-version mutant)");
        expectThrows(IllegalArgumentException.class, () ->
            new Layout("x", "game-1", "X", 0, arena().buttons()), "version 0 rejected");

        // immutability / defensive copy
        List<Button> src = new ArrayList<>(arena().buttons());
        Layout copy = new Layout("copy", "game-1", "Copy", 1, src);
        src.clear();
        check(copy.buttons().size() == 2, "layout defensive-copies button list");
        expectThrows(UnsupportedOperationException.class,
            () -> copy.buttons().add(arena().buttons().get(0)), "button list unmodifiable");

        // accessibility + overlap warnings are advisory and specific
        Layout small = new Layout("small", "game-1", "Small", 1, List.of(
            new Button("tiny", "Tiny", 0.1, 0.1, 0.05, 0.05, 0.5),
            new Button("big", "Big", 0.5, 0.5, 0.20, 0.20, 0.5)));
        List<String> warn = TouchOverlayLayoutModel.accessibilityWarnings(small, 360);
        check(warn.size() == 1 && warn.get(0).contains("tiny"),
            "a11y warning names only the sub-48dp button");
        Layout overlapped = new Layout("ov", "game-1", "Ov", 1, List.of(
            new Button("a", "A", 0.10, 0.10, 0.20, 0.20, 0.5),
            new Button("b", "B", 0.15, 0.15, 0.20, 0.20, 0.5)));
        check(TouchOverlayLayoutModel.layoutWarnings(overlapped, 1000).stream()
                .anyMatch(w -> w.contains("overlap")), "overlap warning reported");

        // ---- store: Simple vs Pro, apply/reset, per-game isolation ----
        LayoutStore store = new LayoutStore();
        check(store.activeLayout("game-1").isDefault(), "new game starts on default");
        check(store.layoutCount("game-1") == 1, "new game has only default");
        plantThrows(IllegalStateException.class,
            () -> store.saveLayout(arena(), Mode.SIMPLE),
            "Simple cannot create layout (Simple-edit mutant)");
        check(store.layoutCount("game-1") == 1, "rejected Simple create changed nothing");
        store.saveLayout(arena(), Mode.PRO);
        check(store.activeLayout("game-1").isDefault(),
            "saveLayout does not auto-apply");
        store.applyLayout("game-1", "arena", Mode.SIMPLE);
        check(store.activeLayout("game-1").id().equals("arena"), "Simple can apply existing layout");
        plant(store.resetToDefault("game-1", Mode.SIMPLE).isDefault()
            && store.activeLayout("game-1").isDefault(),
            "Simple reset-to-default always works (reset-removal mutant)");
        check(store.resetToDefault("never-seen", Mode.SIMPLE).isDefault(),
            "reset works for never-seen game");
        expectThrows(IllegalArgumentException.class,
            () -> store.applyLayout("game-1", "missing", Mode.PRO), "apply unknown layout rejected");
        check(store.activeLayout("game-1").isDefault(), "failed apply leaves active unchanged");
        expectThrows(IllegalArgumentException.class,
            () -> store.applyLayout("game-1", "arena", null), "null mode rejected");
        check(TouchOverlayLayoutModel.canApply(Mode.SIMPLE)
            && !TouchOverlayLayoutModel.canEdit(Mode.SIMPLE)
            && TouchOverlayLayoutModel.canEdit(Mode.PRO), "canApply/canEdit rights matrix");

        // duplicate id/name, reserved default
        expectThrows(IllegalArgumentException.class,
            () -> store.saveLayout(arena(), Mode.PRO), "duplicate layout id rejected");
        expectThrows(IllegalArgumentException.class, () -> store.saveLayout(
            new Layout("arena2", "game-1", "ARENA", 1, arena().buttons()), Mode.PRO),
            "duplicate layout name (case-insensitive) rejected");
        plantThrows(IllegalArgumentException.class, () -> store.saveLayout(
            new Layout("default", "game-1", "Mine", 1, arena().buttons()), Mode.PRO),
            "reserved default id cannot be overwritten (default-overwrite mutant)");

        // per-game isolation: same layout id in another game is independent
        store.saveLayout(new Layout("arena", "game-2", "Arena", 1, arena().buttons()), Mode.PRO);
        store.applyLayout("game-2", "arena", Mode.SIMPLE);
        check(store.activeLayout("game-2").id().equals("arena")
            && store.activeLayout("game-1").isDefault(), "per-game active layout isolation");

        // Pro editing with clamping; Simple and default are protected
        plantThrows(IllegalStateException.class,
            () -> store.moveButton("game-1", "arena", "jump", 0.1, 0.1, Mode.SIMPLE),
            "Simple cannot move button (Simple-edit mutant)");
        Layout moved = store.moveButton("game-1", "arena", "jump", 9.0, 9.0, Mode.PRO);
        check(close(moved.button("jump").x(), 0.86) && close(moved.button("jump").y(), 0.86),
            "Pro move clamped to screen edge");
        Layout resized = store.resizeButton("game-1", "arena", "jump", 9.0, 0.001, Mode.PRO);
        check(close(resized.button("jump").width(), TouchOverlayLayoutModel.MAX_BUTTON_SIZE)
            && close(resized.button("jump").height(), TouchOverlayLayoutModel.MIN_BUTTON_SIZE)
            && close(resized.button("jump").x(), 0.60),
            "Pro resize clamped and position re-clamped inside screen");
        Layout faded = store.setButtonOpacity("game-1", "arena", "jump", 0.0, Mode.PRO);
        check(close(faded.button("jump").opacity(), TouchOverlayLayoutModel.MIN_OPACITY),
            "Pro opacity edit respects floor");
        plantThrows(IllegalStateException.class,
            () -> store.moveButton("game-1", "default", "a", 0.1, 0.1, Mode.PRO),
            "default immutable even in Pro (default-overwrite mutant)");
        expectThrows(IllegalStateException.class,
            () -> store.renameLayout("game-1", "default", "Mine", Mode.PRO),
            "default cannot be renamed");
        expectThrows(IllegalStateException.class,
            () -> store.deleteLayout("game-1", "default", Mode.PRO),
            "default cannot be deleted");
        Layout dup = store.duplicateLayout("game-1", "default", "mine", "Mine", Mode.PRO);
        check(dup.buttons().size() == 8 && store.activeLayout("game-1").isDefault(),
            "duplicate default to customise; not auto-applied");
        expectThrows(IllegalStateException.class,
            () -> store.duplicateLayout("game-1", "default", "mine2", "Mine2", Mode.SIMPLE),
            "Simple cannot duplicate");
        store.renameLayout("game-1", "mine", "My Layout", Mode.PRO);
        check(store.getLayout("game-1", "mine").name().equals("My Layout"), "Pro rename works");
        expectThrows(IllegalArgumentException.class,
            () -> store.renameLayout("game-1", "mine", "Arena", Mode.PRO),
            "rename to duplicate name rejected");
        store.applyLayout("game-1", "mine", Mode.SIMPLE);
        store.deleteLayout("game-1", "mine", Mode.PRO);
        check(store.activeLayout("game-1").isDefault(),
            "deleting active layout falls back to default");
        expectThrows(IllegalStateException.class,
            () -> store.deleteLayout("game-1", "arena", Mode.SIMPLE), "Simple cannot delete");

        // layout cap per game (default + 15 = 16, next rejected)
        LayoutStore capped = new LayoutStore();
        for (int i = 1; i < TouchOverlayLayoutModel.MAX_LAYOUTS_PER_GAME; i++)
            capped.saveLayout(new Layout("lay" + i, "g", "Layout " + i, 1,
                arena().buttons()), Mode.PRO);
        check(capped.layoutCount("g") == TouchOverlayLayoutModel.MAX_LAYOUTS_PER_GAME,
            "layout cap reached exactly");
        expectThrows(IllegalArgumentException.class, () -> capped.saveLayout(
            new Layout("one-more", "g", "One More", 1, arena().buttons()), Mode.PRO),
            "layout cap enforced");

        // ---- export / import round-trip and fail-closed parsing ----
        String exported = TouchOverlayLayoutModel.exportLayout(arena());
        Layout roundTrip = TouchOverlayLayoutModel.parseImport(exported);
        check(roundTrip.equals(arena()), "export/import round-trips exactly");
        check(store.exportLayout("game-1", "arena", Mode.SIMPLE).contains("layoutId=arena"),
            "Simple may export (read-only)");

        plantThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(
                exported.replace("version=1", "version=2")),
            "future version import refused, no migration (future-version mutant)");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("version=1", "version=0")),
            "version 0 import rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("version=1", "version=one")),
            "non-numeric version rejected");
        plantThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport("x".repeat(
                TouchOverlayLayoutModel.MAX_IMPORT_CHARS + 1)),
            "oversized import rejected before parsing (oversize-accept mutant)");
        expectThrows(IllegalArgumentException.class,
            () -> TouchOverlayLayoutModel.parseImport(null), "null import rejected");
        expectThrows(IllegalArgumentException.class,
            () -> TouchOverlayLayoutModel.parseImport("  \n"), "blank import rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace(
                "DREAMPLAY-TOUCH-LAYOUT", "OTHER")), "bad header rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported + "extra=1\n"),
            "trailing content after end rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("end\n", "")),
            "missing end marker rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("buttons=2", "buttons=3")),
            "declared/actual button count mismatch rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("buttons=2", "buttons=0")),
            "zero button count rejected");
        plantThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace(
                "button=fire|", "button=jump|")),
            "duplicate button id in import rejected (duplicate-accept mutant)");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace(
                "name=Arena", "name=Arena\npassword=hunter2")),
            "unknown/credential field in import rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("0.8|0.7", "NaN|0.7")),
            "NaN coordinate in import rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("0.8|0.7", "Infinity|0.7")),
            "Infinity coordinate in import rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("0.8|0.7", "0.99|0.7")),
            "out-of-bounds import rejected, not silently clamped");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("|0.9\n", "|0.01\n")),
            "below-floor opacity in import rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace(
                "button=jump|Jump|", "button=jump|Jump|extra|")),
            "extra button field rejected");
        expectThrows(IllegalArgumentException.class, () ->
            TouchOverlayLayoutModel.parseImport(exported.replace("gameId=game-1\n", "")),
            "missing required field rejected");
        StringBuilder big = new StringBuilder(
            "DREAMPLAY-TOUCH-LAYOUT\nversion=1\nlayoutId=big\ngameId=game-1\nname=Big\nbuttons=33\n");
        for (int i = 0; i < 33; i++)
            big.append("button=b").append(i).append("|B|0.0|0.0|0.02|0.02|0.5\n");
        big.append("end\n");
        expectThrows(IllegalArgumentException.class,
            () -> TouchOverlayLayoutModel.parseImport(big.toString()),
            "33-button import rejected by cap");
        check(TouchOverlayLayoutModel.parseImport(
                exported.replace("\n", "\r\n")).equals(arena()),
            "CRLF import accepted");

        // ---- staged import: no auto-apply, explicit confirm only ----
        LayoutStore imp = new LayoutStore();
        String shared = TouchOverlayLayoutModel.exportLayout(new Layout(
            "shared", "game-9", "Shared", 1, arena().buttons()));
        expectThrows(IllegalStateException.class,
            () -> imp.stageImport(shared, Mode.SIMPLE), "Simple cannot stage import");
        PendingImport pending = imp.stageImport(shared, Mode.PRO);
        plant(imp.activeLayout("game-9").isDefault() && imp.layoutCount("game-9") == 1,
            "staging import neither adds nor applies (auto-apply mutant)");
        plantThrows(IllegalStateException.class,
            () -> imp.confirmImport(pending, false, Mode.PRO),
            "unconfirmed import not applied (auto-apply mutant)");
        check(imp.activeLayout("game-9").isDefault() && imp.layoutCount("game-9") == 1,
            "unconfirmed confirm changed nothing");
        expectThrows(IllegalStateException.class,
            () -> imp.confirmImport(pending, true, Mode.SIMPLE),
            "Simple cannot confirm import");
        Layout applied = imp.confirmImport(pending, true, Mode.PRO);
        check(applied.id().equals("shared")
            && imp.activeLayout("game-9").id().equals("shared"),
            "explicitly confirmed import is added and applied");
        expectThrows(IllegalArgumentException.class,
            () -> imp.confirmImport(pending, true, Mode.PRO),
            "re-confirming same import rejected as duplicate");
        check(imp.resetToDefault("game-9", Mode.SIMPLE).isDefault(),
            "reset still available after import applied");
        String defaultExport = TouchOverlayLayoutModel.exportLayout(
            TouchOverlayLayoutModel.defaultLayout("game-9"));
        PendingImport defaultPending = imp.stageImport(defaultExport, Mode.PRO);
        plantThrows(IllegalArgumentException.class,
            () -> imp.confirmImport(defaultPending, true, Mode.PRO),
            "import cannot overwrite factory default (default-overwrite mutant)");
        check(imp.activeLayout("game-9").isDefault(),
            "rejected default import left active on factory default");

        System.out.println("checks=" + checks + " plants=" + plants
            + " failures=" + failures);
        if (failures > 0) { System.out.println("RESULT FAIL"); System.exit(1); }
        System.out.println("RESULT ALL PASS");
    }
}
