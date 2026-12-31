package com.dreamscape.dreamplay.core;
import java.util.List;
import java.util.Set;

/** Planted-check tests: each conflict kind is planted and must be caught;
 *  clean/allowed shapes are planted and must NOT be flagged. */
public final class RemapModelTest {
    private static int checks = 0, failures = 0;

    private static void check(String name, boolean cond) {
        checks++;
        if (!cond) { failures++; System.out.println("FAIL: " + name); }
    }
    private static boolean has(List<RemapModel.Conflict> cs, RemapModel.ConflictKind k) {
        return cs.stream().anyMatch(c -> c.kind() == k);
    }
    private static boolean throwsExpected(Runnable r) {
        try { r.run(); return false; } catch (IllegalArgumentException | IllegalStateException e) { return true; }
    }
    private static RemapModel.Profile profile(RemapModel.Binding... bs) {
        return new RemapModel.Profile("game1", List.of(bs),
                RemapModel.DEFAULT_EXCLUSIVE, RemapModel.DEFAULT_RESERVED);
    }

    public static void main(String[] args) {
        // --- presets are clean (negative control) ---
        for (String name : RemapModel.presetNames())
            check("preset clean " + name, RemapModel.detect(RemapModel.preset(name, "game1")).isEmpty());
        check("unknown preset refused", throwsExpected(() -> RemapModel.preset("NOPE", "game1")));

        // --- planted conflicts, one per kind ---
        check("planted duplicate source", has(RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "JUMP"),
                new RemapModel.Binding("KEY_Q", "BACK"))),
                RemapModel.ConflictKind.DUPLICATE_SOURCE));
        check("planted duplicate exclusive target", has(RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "MOVE_FORWARD"),
                new RemapModel.Binding("KEY_R", "MOVE_FORWARD"))),
                RemapModel.ConflictKind.DUPLICATE_EXCLUSIVE_TARGET));
        check("non-exclusive duplicate target allowed", RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "JUMP"),
                new RemapModel.Binding("PAD_A", "JUMP"))).isEmpty());
        check("planted reserved source hard", has(RemapModel.detect(profile(
                new RemapModel.Binding("SYS_HOME", "JUMP"))),
                RemapModel.ConflictKind.RESERVED_SOURCE));
        check("planted reserved chord member hard", has(RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "JUMP", Set.of("SYS_POWER")))),
                RemapModel.ConflictKind.RESERVED_SOURCE));
        check("planted chord subset conflict", has(RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "JUMP"),
                new RemapModel.Binding("KEY_Q", "BACK", Set.of("KEY_SHIFT")))),
                RemapModel.ConflictKind.CHORD_CONFLICT));
        check("disjoint chords sharing source allowed", RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "JUMP", Set.of("KEY_SHIFT")),
                new RemapModel.Binding("KEY_Q", "BACK", Set.of("KEY_CTRL")))).isEmpty());
        check("planted self chord hard", has(RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "JUMP", Set.of("KEY_Q")))),
                RemapModel.ConflictKind.SELF_CHORD));
        check("planted invalid id hard", has(RemapModel.detect(profile(
                new RemapModel.Binding("bad id!", "JUMP"))),
                RemapModel.ConflictKind.INVALID_ID));
        check("planted oversize chord hard", has(RemapModel.detect(profile(
                new RemapModel.Binding("KEY_Q", "JUMP", Set.of("A", "B", "C", "D")))),
                RemapModel.ConflictKind.INVALID_ID));

        // --- Simple: presets + swap only ---
        RemapModel.Store store = new RemapModel.Store();
        RemapModel.Editor simple = store.editor("game1", RemapModel.Mode.SIMPLE);
        simple.applyPreset("LEFT_HANDED");
        check("simple preset applied", simple.draft().bindings().stream()
                .anyMatch(b -> b.source().equals("KEY_UP")));
        simple.swapTwoControls("KEY_UP", "KEY_ENTER");
        check("simple swap exchanges targets", simple.draft().bindings().stream()
                .anyMatch(b -> b.source().equals("KEY_UP") && b.target().equals("JUMP"))
                && simple.draft().bindings().stream()
                .anyMatch(b -> b.source().equals("KEY_ENTER") && b.target().equals("MOVE_FORWARD")));
        check("simple direct remap refused",
                throwsExpected(() -> simple.remap("KEY_Q", "JUMP", Set.of())));
        check("simple addBinding refused",
                throwsExpected(() -> simple.addBinding(new RemapModel.Binding("KEY_Q", "JUMP"))));
        check("simple removeBinding refused",
                throwsExpected(() -> simple.removeBinding("KEY_UP", Set.of())));
        check("swap missing control refused",
                throwsExpected(() -> simple.swapTwoControls("KEY_UP", "KEY_NOPE")));
        check("swap same control refused",
                throwsExpected(() -> simple.swapTwoControls("KEY_UP", "KEY_UP")));
        check("simple clean save", simple.save(false).saved() && store.hasSaved("game1"));

        // --- Pro: full remap, confirm-to-save-with-conflicts ---
        RemapModel.Editor pro = store.editor("game2", RemapModel.Mode.PRO);
        pro.remap("KEY_W", "JUMP", Set.of());
        check("pro remap replaces trigger", pro.draft().bindings().stream()
                .filter(b -> b.source().equals("KEY_W")).count() == 1
                && pro.draft().bindings().stream()
                .anyMatch(b -> b.source().equals("KEY_W") && b.target().equals("JUMP")));
        pro.addBinding(new RemapModel.Binding("KEY_W", "BACK")); // planted duplicate source
        check("pro draft shows conflict", has(pro.conflicts(), RemapModel.ConflictKind.DUPLICATE_SOURCE));
        RemapModel.SaveResult refused = pro.save(false);
        check("save with conflicts without confirm refused", !refused.saved());
        check("store unchanged after refused save", !store.hasSaved("game2"));
        check("save with conflicts + explicit confirm saved", pro.save(true).saved() && store.hasSaved("game2"));

        // --- hard conflicts blocked even with confirm; reset always available ---
        RemapModel.Editor pro2 = store.editor("game3", RemapModel.Mode.PRO);
        pro2.addBinding(new RemapModel.Binding("SYS_HOME", "JUMP"));
        check("reserved save blocked even with confirm", !pro2.save(true).saved());
        check("store unchanged after hard-blocked save", !store.hasSaved("game3"));
        pro2.reset();
        check("reset from hard-conflicted draft restores clean default",
                pro2.conflicts().isEmpty()
                && pro2.draft().equals(RemapModel.preset("DEFAULT", "game3")));
        RemapModel.Editor simpleBroken = store.editor("game3", RemapModel.Mode.SIMPLE);
        simpleBroken.applyPreset("GAMEPAD");
        simpleBroken.reset();
        check("reset available in Simple too",
                simpleBroken.draft().equals(RemapModel.preset("DEFAULT", "game3")));

        // --- per-game isolation ---
        check("per-game profiles isolated",
                store.savedProfile("game1").bindings().stream()
                        .anyMatch(b -> b.source().equals("KEY_UP"))
                && store.savedProfile("game2").bindings().stream()
                        .anyMatch(b -> b.source().equals("KEY_W") && b.target().equals("BACK")));

        // --- export / import: never auto-apply ---
        String exported = store.exportRemap("game1");
        RemapModel.Store store2 = new RemapModel.Store();
        RemapModel.PendingImport pending = store2.importRemap(exported);
        check("import does not auto-apply", !store2.hasSaved("game1") && store2.pendingCount() == 1);
        check("confirm import applies", store2.confirmImport(pending, false).saved()
                && store2.hasSaved("game1"));
        check("roundtrip bindings preserved",
                store2.savedProfile("game1").bindings().size()
                        == store.savedProfile("game1").bindings().size());
        check("double confirm refused", !store2.confirmImport(pending, true).saved());

        RemapModel.PendingImport discarded = store2.importRemap(exported.replace("game=game1", "game=game9"));
        check("discard import", store2.discardImport(discarded) && !store2.hasSaved("game9"));
        check("confirm after discard refused", !store2.confirmImport(discarded, true).saved());

        // --- import validation: version, caps, malformed (planted) ---
        check("unknown version refused", throwsExpected(
                () -> store2.importRemap(exported.replace("v1", "v99"))));
        check("oversize import refused", throwsExpected(
                () -> store2.importRemap("DREAMPLAY-REMAP v1\n" + "x".repeat(70000))));
        check("bad header refused", throwsExpected(() -> store2.importRemap("hello\nend\n")));
        check("missing end refused", throwsExpected(
                () -> store2.importRemap(exported.replace("end\n", ""))));
        check("unknown line refused", throwsExpected(
                () -> store2.importRemap(exported.replace("end\n", "bogus=1\nend\n"))));
        StringBuilder many = new StringBuilder("DREAMPLAY-REMAP v1\ngame=gameX\nexclusive=-\nreserved=-\n");
        for (int i = 0; i < RemapModel.MAX_BINDINGS + 1; i++)
            many.append("bind=KEY_").append(i).append(">JUMP>-\n");
        many.append("end\n");
        check("too many bindings refused", throwsExpected(() -> store2.importRemap(many.toString())));

        // --- imported soft conflict still needs confirm; hard never applies ---
        String soft = "DREAMPLAY-REMAP v1\ngame=gameSoft\nexclusive=MOVE_FORWARD\nreserved=-\n"
                + "bind=KEY_Q>MOVE_FORWARD>-\nbind=KEY_R>MOVE_FORWARD>-\nend\n";
        RemapModel.PendingImport softPending = store2.importRemap(soft);
        check("imported soft conflict not auto-applied", !store2.hasSaved("gameSoft"));
        check("imported soft conflict confirm without flag refused",
                !store2.confirmImport(softPending, false).saved() && !store2.hasSaved("gameSoft"));
        check("imported soft conflict confirm with flag applies",
                store2.confirmImport(softPending, true).saved() && store2.hasSaved("gameSoft"));
        String hard = "DREAMPLAY-REMAP v1\ngame=gameHard\nexclusive=-\nreserved=SYS_HOME\n"
                + "bind=SYS_HOME>JUMP>-\nend\n";
        RemapModel.PendingImport hardPending = store2.importRemap(hard);
        check("imported reserved hard-blocked even with confirm",
                !store2.confirmImport(hardPending, true).saved() && !store2.hasSaved("gameHard"));

        System.out.println("checks=" + checks + " failures=" + failures);
        if (failures > 0) System.exit(1);
        System.out.println("ALL PASS");
    }
}
