package com.dreamscape.dreamplay.core;
import java.util.List;

/** Staging tests + planted probes. Prints checks/failures; exit 1 on any failure. */
public final class DiskGuardModelTest {
    static int checks = 0, failures = 0;
    static final long GIB = 1L << 30, MIB = 1L << 20, TIB = 1L << 40;

    static void check(String name, boolean cond) {
        checks++;
        if (!cond) { failures++; System.out.println("FAIL: " + name); }
    }
    static void plant(String name, boolean cond) { check("PLANT " + name, cond); }
    static void expectThrow(String name, Runnable r) {
        checks++;
        try { r.run(); failures++; System.out.println("FAIL(no-throw): " + name); }
        catch (RuntimeException expected) { /* ok */ }
    }

    static DiskGuardModel pro() {
        // capacity 64GiB, low<8GiB, critical<2GiB, hysteresis 1GiB
        return new DiskGuardModel(DiskGuardModel.Mode.PRO, 64 * GIB, 8 * GIB, 2 * GIB, 1 * GIB);
    }
    static DiskGuardModel stocked(DiskGuardModel.Mode mode) {
        DiskGuardModel g = new DiskGuardModel(mode, 64 * GIB, 8 * GIB, 2 * GIB, 1 * GIB);
        g.addItem("game-a", DiskGuardModel.Category.GAME, 20 * GIB);
        g.addItem("container-a", DiskGuardModel.Category.CONTAINER, 10 * GIB);
        g.addItem("save-a", DiskGuardModel.Category.SAVE, 100 * MIB);
        g.addItem("backup-a", DiskGuardModel.Category.BACKUP, 500 * MIB);
        g.addItem("shader-a", DiskGuardModel.Category.SHADER_CACHE, 2 * GIB);
        g.addItem("dl-a", DiskGuardModel.Category.DOWNLOAD_CACHE, 1 * GIB);
        g.addItem("log-a", DiskGuardModel.Category.LOG, 50 * MIB);
        g.addItem("log-empty", DiskGuardModel.Category.LOG, 0);
        return g;
    }

    public static void main(String[] args) {
        // ---- Hysteresis ----
        DiskGuardModel g = pro();
        check("starts OK", g.state() == DiskGuardModel.GuardState.OK);
        check("free=low exactly stays OK (enter is <)", g.refreshFreeSpace(8 * GIB) == DiskGuardModel.GuardState.OK);
        check("free below low -> LOW", g.refreshFreeSpace(8 * GIB - 1) == DiskGuardModel.GuardState.LOW);
        plant("hysteresis: back above low but inside band stays LOW",
                g.refreshFreeSpace(8 * GIB + 512 * MIB) == DiskGuardModel.GuardState.LOW);
        plant("hysteresis: flapping around low does not clear warning",
                g.refreshFreeSpace(8 * GIB - 1) == DiskGuardModel.GuardState.LOW
                && g.refreshFreeSpace(8 * GIB + 1) == DiskGuardModel.GuardState.LOW);
        check("free clears low+hyst -> OK", g.refreshFreeSpace(9 * GIB) == DiskGuardModel.GuardState.OK);
        check("plunge -> CRITICAL", g.refreshFreeSpace(1 * GIB) == DiskGuardModel.GuardState.CRITICAL);
        plant("hysteresis: above critical but inside band stays CRITICAL",
                g.refreshFreeSpace(2 * GIB + 512 * MIB) == DiskGuardModel.GuardState.CRITICAL);
        check("clears critical+hyst -> LOW (not OK)", g.refreshFreeSpace(3 * GIB) == DiskGuardModel.GuardState.LOW);
        check("bytesToFree from LOW@3GiB = 6GiB", g.bytesToFreeToReturnToOk() == 6 * GIB);
        check("recover fully -> OK, need=0",
                g.refreshFreeSpace(20 * GIB) == DiskGuardModel.GuardState.OK && g.bytesToFreeToReturnToOk() == 0);
        expectThrow("negative reported free refused", () -> g.refreshFreeSpace(-1));
        expectThrow("reported free > capacity refused", () -> g.refreshFreeSpace(65 * GIB));
        expectThrow("bad thresholds critical>=low", () ->
                new DiskGuardModel(DiskGuardModel.Mode.PRO, 64 * GIB, 2 * GIB, 8 * GIB, 1 * GIB));
        expectThrow("zero hysteresis refused (would flap)", () ->
                new DiskGuardModel(DiskGuardModel.Mode.PRO, 64 * GIB, 8 * GIB, 2 * GIB, 0));
        expectThrow("critical+hyst reaching low refused", () ->
                new DiskGuardModel(DiskGuardModel.Mode.PRO, 64 * GIB, 8 * GIB, 7 * GIB, 1 * GIB));
        DiskGuardModel def = DiskGuardModel.withDefaults(DiskGuardModel.Mode.SIMPLE, 128 * GIB);
        check("defaults ordered", def.criticalEnterBytes() < def.lowEnterBytes()
                && def.lowEnterBytes() + def.hysteresisBytes() <= def.capacityBytes());

        // ---- Safe plan: cache/log only, ranked ----
        DiskGuardModel s = stocked(DiskGuardModel.Mode.PRO);
        DiskGuardModel.CleanupPlan safe = s.buildSafePlan();
        check("safe plan has 3 items (zero-size log excluded)", safe.items().size() == 3);
        check("ranked log, shader, download",
                safe.items().get(0).id().equals("log-a")
                && safe.items().get(1).id().equals("shader-a")
                && safe.items().get(2).id().equals("dl-a"));
        plant("safe plan never contains save/container/game/backup",
                safe.items().stream().noneMatch(p -> p.category().requiresExplicitPerItem()));
        check("safe total = 3GiB+50MiB", safe.totalReclaimableBytes() == 3 * GIB + 50 * MIB);
        check("safeReclaimable matches plan", s.safeReclaimableBytes() == safe.totalReclaimableBytes());
        expectThrow("plan items unmodifiable", () -> safe.items().clear());

        // ranking within category: size desc, then id
        DiskGuardModel r = pro();
        r.addItem("log-small", DiskGuardModel.Category.LOG, 10 * MIB);
        r.addItem("log-big", DiskGuardModel.Category.LOG, 90 * MIB);
        r.addItem("log-big-b", DiskGuardModel.Category.LOG, 90 * MIB);
        List<DiskGuardModel.Candidate> cand = r.candidates();
        check("within-category ranking size desc then id",
                cand.get(0).id().equals("log-big") && cand.get(1).id().equals("log-big-b")
                && cand.get(2).id().equals("log-small"));

        // candidates() full ranking incl protected last + flags
        List<DiskGuardModel.Candidate> all = s.candidates();
        check("candidates last is GAME", all.get(all.size() - 1).category() == DiskGuardModel.Category.GAME);
        check("protected candidates flagged explicit",
                all.stream().filter(c -> c.tier() != DiskGuardModel.Tier.SAFE)
                        .allMatch(DiskGuardModel.Candidate::requiresExplicitPerItem));

        // ---- Confirm tokens: bound to item+size, plan-only ----
        String logToken = safe.items().get(0).confirmToken();
        plant("wrong token refused",
                s.confirmItem(safe, "log-a", "deadbeef") == DiskGuardModel.ConfirmResult.TOKEN_MISMATCH);
        plant("token of another item refused",
                s.confirmItem(safe, "shader-a", logToken) == DiskGuardModel.ConfirmResult.TOKEN_MISMATCH);
        plant("item not in plan refused (save via safe plan)",
                s.confirmItem(safe, "save-a", logToken) == DiskGuardModel.ConfirmResult.ITEM_NOT_IN_PLAN);
        int beforeCount = s.itemCount(); long beforeUsed = s.usedBytes();
        check("confirm ok = CONFIRMED_PLAN_ONLY",
                s.confirmItem(safe, "log-a", logToken) == DiskGuardModel.ConfirmResult.CONFIRMED_PLAN_ONLY);
        plant("confirm deletes nothing: inventory unchanged",
                s.itemCount() == beforeCount && s.usedBytes() == beforeUsed && s.item("log-a") != null);
        check("re-confirm = ALREADY_CONFIRMED",
                s.confirmItem(safe, "log-a", logToken) == DiskGuardModel.ConfirmResult.ALREADY_CONFIRMED);
        check("projected free saturates at capacity",
                safe.projectedFreeBytes(63 * GIB, 64 * GIB) == 64 * GIB);

        // ---- Stale invalidation ----
        DiskGuardModel.CleanupPlan p1 = s.buildSafePlan();
        String shaderToken1 = p1.items().get(1).confirmToken();
        s.resizeItem("shader-a", 2 * GIB); // same size: no-op
        check("same-size resize keeps plan fresh", !s.isStale(p1));
        s.resizeItem("shader-a", 3 * GIB); // size change
        plant("resize invalidates plan (stale)", s.isStale(p1));
        plant("confirm on stale plan refused even with old token",
                s.confirmItem(p1, "shader-a", shaderToken1) == DiskGuardModel.ConfirmResult.STALE_PLAN);
        DiskGuardModel.CleanupPlan p2 = s.buildSafePlan();
        String shaderToken2 = p2.items().stream().filter(p -> p.id().equals("shader-a"))
                .findFirst().orElseThrow().confirmToken();
        plant("token bound to size: new size => new token", !shaderToken1.equals(shaderToken2));
        plant("old token fails on fresh plan",
                s.confirmItem(p2, "shader-a", shaderToken1) == DiskGuardModel.ConfirmResult.TOKEN_MISMATCH);
        s.addItem("log-b", DiskGuardModel.Category.LOG, MIB);
        plant("add invalidates plan", s.isStale(p2));
        DiskGuardModel.CleanupPlan p3 = s.buildSafePlan();
        s.removeFromInventory("log-b");
        plant("remove invalidates plan", s.isStale(p3));
        DiskGuardModel.CleanupPlan p4 = s.buildSafePlan();
        s.refreshFreeSpace(4 * GIB);
        check("free-space refresh alone does not stale plan", !s.isStale(p4));

        // foreign plan
        DiskGuardModel other = stocked(DiskGuardModel.Mode.PRO);
        DiskGuardModel.CleanupPlan foreign = other.buildSafePlan();
        plant("foreign plan refused",
                s.confirmItem(foreign, "log-a", foreign.items().get(0).confirmToken())
                        == DiskGuardModel.ConfirmResult.FOREIGN_PLAN);

        // ---- Explicit plan (Pro): protected only when individually named ----
        DiskGuardModel e = stocked(DiskGuardModel.Mode.PRO);
        DiskGuardModel.CleanupPlan expl = e.buildExplicitPlan(List.of("game-a", "save-a", "log-a"));
        check("explicit plan ranked safe first despite input order",
                expl.items().get(0).id().equals("log-a") && expl.items().get(2).id().equals("game-a"));
        check("explicit protected flagged", expl.items().stream()
                .filter(p -> p.id().equals("game-a") || p.id().equals("save-a"))
                .allMatch(DiskGuardModel.PlanItem::requiresExplicitPerItem));
        expectThrow("explicit plan empty refused", () -> e.buildExplicitPlan(List.of()));
        expectThrow("explicit plan duplicate refused", () -> e.buildExplicitPlan(List.of("save-a", "save-a")));
        expectThrow("explicit plan unknown id refused", () -> e.buildExplicitPlan(List.of("nope")));
        expectThrow("explicit plan zero-size refused", () -> e.buildExplicitPlan(List.of("log-empty")));
        String gameToken = expl.items().stream().filter(p -> p.id().equals("game-a"))
                .findFirst().orElseThrow().confirmToken();
        check("explicit game confirm needs its own token",
                e.confirmItem(expl, "game-a", gameToken) == DiskGuardModel.ConfirmResult.CONFIRMED_PLAN_ONLY
                && e.item("game-a") != null);

        // ---- Simple mode restrictions ----
        DiskGuardModel simple = stocked(DiskGuardModel.Mode.SIMPLE);
        simple.refreshFreeSpace(1 * GIB);
        DiskGuardModel.SimpleView sv = simple.simpleView();
        check("simple view CRITICAL + plain warning + safe-clean available",
                sv.state() == DiskGuardModel.GuardState.CRITICAL
                && sv.safeCleanAvailable() && sv.plainWarning().contains("almost full"));
        plant("simple warning leaks no item ids/categories",
                !sv.plainWarning().contains("game-a") && !sv.plainWarning().contains("SAVE")
                && !sv.plainWarning().contains("CONTAINER"));
        check("simple can build safe plan", simple.buildSafePlan().items().size() == 3);
        plant("simple explicit plan refused",
                throwsIllegalState(() -> simple.buildExplicitPlan(List.of("save-a"))));
        plant("simple proView refused", throwsIllegalState(simple::proView));
        plant("simple candidates refused", throwsIllegalState(simple::candidates));
        // mode downgrade blocks confirming an explicit plan built in Pro
        DiskGuardModel m = stocked(DiskGuardModel.Mode.PRO);
        DiskGuardModel.CleanupPlan mp = m.buildExplicitPlan(List.of("save-a"));
        String saveToken = mp.items().get(0).confirmToken();
        m.setMode(DiskGuardModel.Mode.SIMPLE);
        plant("explicit plan confirm forbidden after downgrade to Simple",
                m.confirmItem(mp, "save-a", saveToken) == DiskGuardModel.ConfirmResult.MODE_FORBIDDEN);

        // ---- Pro view ----
        DiskGuardModel pv = stocked(DiskGuardModel.Mode.PRO);
        pv.refreshFreeSpace(4 * GIB); // LOW, need 5GiB to return OK; safe=3GiB+50MiB insufficient
        DiskGuardModel.ProView view = pv.proView();
        check("pro per-category detail present for all 7 categories", view.perCategory().size() == 7);
        check("pro game total", view.perCategory().get(DiskGuardModel.Category.GAME).totalBytes() == 20 * GIB);
        check("pro need=5GiB and safe plan insufficient",
                view.bytesToFreeToReturnToOk() == 5 * GIB && !view.safePlanSufficient());
        expectThrow("pro per-category map unmodifiable", () -> view.perCategory().clear());

        // ---- Accounting overflow caps ----
        DiskGuardModel big = new DiskGuardModel(DiskGuardModel.Mode.PRO,
                DiskGuardModel.MAX_CAPACITY_BYTES, 8 * GIB, 2 * GIB, 1 * GIB);
        for (int i = 0; i < 5; i++)
            big.addItem("game-" + i, DiskGuardModel.Category.GAME, DiskGuardModel.MAX_ITEM_BYTES);
        plant("overflow: category total saturates at cap, never wraps negative",
                big.categoryTotalBytes(DiskGuardModel.Category.GAME) == DiskGuardModel.ACCOUNTING_CAP_BYTES
                && big.categoryAccountingCapped(DiskGuardModel.Category.GAME));
        plant("overflow: usedBytes capped + flag", big.usedBytes() == DiskGuardModel.ACCOUNTING_CAP_BYTES
                && big.accountingCapped());
        check("saturatingAdd unit", DiskGuardModel.saturatingAdd(Long.MAX_VALUE - 1, Long.MAX_VALUE - 1,
                DiskGuardModel.ACCOUNTING_CAP_BYTES) == DiskGuardModel.ACCOUNTING_CAP_BYTES);
        DiskGuardModel.CleanupPlan bigSafe = big.buildSafePlan();
        check("huge protected items never enter safe plan", bigSafe.items().isEmpty()
                && bigSafe.totalReclaimableBytes() == 0);

        // ---- Input validation ----
        DiskGuardModel v = pro();
        expectThrow("negative size refused", () -> v.addItem("x", DiskGuardModel.Category.LOG, -1));
        expectThrow("oversize item refused", () ->
                v.addItem("x", DiskGuardModel.Category.LOG, DiskGuardModel.MAX_ITEM_BYTES + 1));
        expectThrow("null category refused (unknown never auto-clean)", () -> v.addItem("x", null, MIB));
        expectThrow("path-like id refused", () -> v.addItem("../etc", DiskGuardModel.Category.LOG, MIB));
        expectThrow("slash id refused", () -> v.addItem("a/b", DiskGuardModel.Category.LOG, MIB));
        v.addItem("dup", DiskGuardModel.Category.LOG, MIB);
        expectThrow("duplicate id refused", () -> v.addItem("dup", DiskGuardModel.Category.LOG, MIB));
        expectThrow("resize unknown refused", () -> v.resizeItem("nope", MIB));
        check("remove unknown = false", !v.removeFromInventory("nope"));

        System.out.println("checks=" + checks + " failures=" + failures);
        if (failures > 0) { System.out.println("FAIL"); System.exit(1); }
        System.out.println("ALL PASS");
    }

    static boolean throwsIllegalState(Runnable r) {
        try { r.run(); return false; } catch (IllegalStateException e) { return true; }
    }
}
