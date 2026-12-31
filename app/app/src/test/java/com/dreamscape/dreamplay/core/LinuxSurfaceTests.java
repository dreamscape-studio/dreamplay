package com.dreamscape.dreamplay.core;

import com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Arch;
import com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Kind;
import com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Plan;
import com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Request;
import com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Runtime;
import com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Session;
import com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Surface;

/**
 * O6 lane-linux tests: Linux program surface separated from the game
 * surface, proot/Box64/FEX policy. Includes planted cases that MUST be
 * refused (Windows binary, real root, kernel module, unknown arch,
 * unpinned component, traversal id) and planted surface-mixing that must
 * stay impossible (shared roots, two games at once, desktop+game on weak).
 *
 * <p>Standalone: {@code main} runs only this lane. {@code run()} returns
 * {passed, failed} for the Leader to wire into CoreTests.
 */
public final class LinuxSurfaceTests {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static Request req(String id, Kind kind, Arch arch) {
        return new Request(id, kind, arch, false, false, false, false, false, true);
    }

    public static void main(String[] args) {
        int[] r = run();
        System.out.println("----");
        System.out.println("RESULT: " + r[0] + " passed, " + r[1] + " failed");
        if (r[1] > 0) System.exit(1);
    }

    public static int[] run() {
        passed = 0;
        failed = 0;
        DeviceTier weak = DeviceTier.WEAK;
        DeviceTier strong = DeviceTier.STRONG;

        // --- Surface separation is structural ---
        Plan prog = LinuxSurfacePolicy.decide(req("libreoffice", Kind.PROGRAM, Arch.ARM64), weak);
        Plan game = LinuxSurfacePolicy.decide(req("linux-game", Kind.GAME, Arch.ARM64), weak);
        check("O6 program -> PROGRAMS surface", prog.surface() == Surface.PROGRAMS);
        check("O6 game -> GAMES surface", game.surface() == Surface.GAMES);
        check("O6 program session is DESKTOP", prog.session() == Session.DESKTOP);
        check("O6 game session is fullscreen single app",
                game.session() == Session.FULLSCREEN_SINGLE_APP);
        check("O6 program root namespace", "linux-programs/libreoffice".equals(prog.storageRoot()));
        check("O6 game root namespace", "linux-games/linux-game".equals(game.storageRoot()));
        check("O6 same id on both surfaces still disjoint roots",
                LinuxSurfacePolicy.rootsDisjoint(
                        LinuxSurfacePolicy.storageRoot(Surface.PROGRAMS, "same-id"),
                        LinuxSurfacePolicy.storageRoot(Surface.GAMES, "same-id")));
        check("O6 cache roots disjoint across surfaces",
                LinuxSurfacePolicy.rootsDisjoint(prog.cacheRoot(), game.cacheRoot()));
        check("O6 PLANTED nested root is NOT disjoint",
                !LinuxSurfacePolicy.rootsDisjoint("linux-games/x", "linux-games/x/cache"));
        check("O6 programs have no FPS cap", prog.fpsCap() == 0);
        check("O6 weak game capped 960x544@30",
                game.maxWidth() == 960 && game.maxHeight() == 544 && game.fpsCap() == 30);
        Plan strongGame = LinuxSurfacePolicy.decide(req("linux-game", Kind.GAME, Arch.X86_64), strong);
        check("O6 strong game uses Linux Light caps",
                strongGame.maxWidth() == Preset.LINUX_LIGHT.width()
                        && strongGame.fpsCap() == Preset.LINUX_LIGHT.fpsCap());

        // --- Concurrency: surfaces do not stack on weak hardware ---
        check("O6 PLANTED two games never concurrent",
                !LinuxSurfacePolicy.canRunConcurrently(strong, Surface.GAMES, Surface.GAMES));
        check("O6 PLANTED desktop+game refused on weak",
                !LinuxSurfacePolicy.canRunConcurrently(weak, Surface.PROGRAMS, Surface.GAMES));
        check("O6 desktop+game allowed on strong",
                LinuxSurfacePolicy.canRunConcurrently(strong, Surface.PROGRAMS, Surface.GAMES));
        check("O6 two programs allowed on weak",
                LinuxSurfacePolicy.canRunConcurrently(weak, Surface.PROGRAMS, Surface.PROGRAMS));

        // --- Runtime policy: native first, then translation by device ---
        check("O6 ARM64 program native, no proot by default",
                prog.allowed() && prog.runtime() == Runtime.NATIVE && !prog.prootRootfs());
        Plan distro = LinuxSurfacePolicy.decide(new Request("xfce-app", Kind.PROGRAM,
                Arch.ARM64, true, false, false, false, false, true), weak);
        check("O6 ARM64 program needing distro -> native + proot rootfs",
                distro.allowed() && distro.runtime() == Runtime.NATIVE && distro.prootRootfs());
        check("O6 proot plan warns it is not a sandbox",
                distro.warnings().stream().anyMatch(w -> w.contains("not a sandbox")));
        Plan weakX64Game = LinuxSurfacePolicy.decide(req("x64-game", Kind.GAME, Arch.X86_64), weak);
        check("O6 weak x86-64 game -> Box64 (FEX NOT VERIFIED weak)",
                weakX64Game.runtime() == Runtime.BOX64
                        && weakX64Game.warnings().stream().anyMatch(w -> w.contains("NOT VERIFIED")));
        Plan weakX64Fex = LinuxSurfacePolicy.decide(new Request("x64-game", Kind.GAME,
                Arch.X86_64, false, false, false, false, true, true), weak);
        check("O6 PLANTED FEX opt-in on weak still downgraded to Box64",
                weakX64Fex.runtime() == Runtime.BOX64);
        check("O6 strong x86-64 game -> FEX (Linux Light)",
                strongGame.runtime() == Runtime.FEX);
        Plan strongProg = LinuxSurfacePolicy.decide(req("x64-prog", Kind.PROGRAM, Arch.X86_64), strong);
        check("O6 strong x86-64 program defaults to Box64",
                strongProg.runtime() == Runtime.BOX64);
        Plan strongProgFex = LinuxSurfacePolicy.decide(new Request("x64-prog", Kind.PROGRAM,
                Arch.X86_64, false, false, false, false, true, true), strong);
        check("O6 strong program FEX only on explicit opt-in",
                strongProgFex.runtime() == Runtime.FEX
                        && strongProgFex.warnings().stream().anyMatch(w -> w.contains("opt-in")));
        Plan x32 = LinuxSurfacePolicy.decide(req("old-prog", Kind.PROGRAM, Arch.X86_32), strong);
        check("O6 x86-32 -> Box86", x32.runtime() == Runtime.BOX86);
        Plan x64Distro = LinuxSurfacePolicy.decide(new Request("x64-prog", Kind.PROGRAM,
                Arch.X86_64, true, false, false, false, false, true), weak);
        check("O6 weak x86-64 distro program -> Box64 inside proot rootfs",
                x64Distro.runtime() == Runtime.BOX64 && x64Distro.prootRootfs()
                        && x64Distro.surface() == Surface.PROGRAMS);

        // --- Licence gate strings ---
        check("O6 Box64 licence recorded MIT",
                LinuxSurfacePolicy.licenceOf(Runtime.BOX64, false).contains("MIT"));
        check("O6 FEX licence recorded MIT",
                LinuxSurfacePolicy.licenceOf(Runtime.FEX, false).contains("MIT"));
        check("O6 proot licence flags verify-at-pin",
                LinuxSurfacePolicy.licenceOf(Runtime.NATIVE, true).contains("verify"));

        // --- Planted refusals ---
        checkRefused("O6 PLANTED Windows binary refused on Linux surface",
                new Request("win-game", Kind.GAME, Arch.X86_64,
                        false, false, false, true, false, true), strong, "Wine");
        checkRefused("O6 PLANTED real-root requirement refused",
                new Request("rooty", Kind.PROGRAM, Arch.ARM64,
                        true, true, false, false, false, true), strong, "root");
        checkRefused("O6 PLANTED kernel-module requirement refused",
                new Request("kmod", Kind.PROGRAM, Arch.ARM64,
                        false, false, true, false, false, true), strong, "kernel");
        checkRefused("O6 PLANTED unknown arch refused, never guessed",
                req("mystery", Kind.GAME, Arch.UNKNOWN), strong, "Unknown");
        checkRefused("O6 PLANTED unpinned/unhashed component refused",
                new Request("x64-game", Kind.GAME, Arch.X86_64,
                        false, false, false, false, false, false), strong, "pinned");
        checkRefused("O6 PLANTED traversal id refused",
                req("../evil", Kind.PROGRAM, Arch.ARM64), weak, "Invalid");
        checkRefused("O6 PLANTED slash id refused",
                req("a/b", Kind.GAME, Arch.ARM64), weak, "Invalid");

        boolean threw = false;
        try { LinuxSurfacePolicy.storageRoot(Surface.GAMES, "../evil"); }
        catch (IllegalArgumentException e) { threw = true; }
        check("O6 PLANTED storageRoot traversal throws", threw);

        return new int[]{passed, failed};
    }

    private static void checkRefused(String name, Request req, DeviceTier tier, String reasonPart) {
        Plan p = LinuxSurfacePolicy.decide(req, tier);
        check(name, !p.allowed() && p.runtime() == null && p.storageRoot() == null
                && p.refusalReason() != null && p.refusalReason().contains(reasonPart));
    }
}
