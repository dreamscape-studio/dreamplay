package com.dreamscape.dreamplay.core;
import com.dreamscape.dreamplay.core.CoverCache.ClearPlan;
import com.dreamscape.dreamplay.core.CoverCache.EvictionPlan;
import com.dreamscape.dreamplay.core.CoverCache.FetchPlan;
import com.dreamscape.dreamplay.core.CoverCache.FetchState;
import com.dreamscape.dreamplay.core.CoverCache.MatchKind;
import com.dreamscape.dreamplay.core.CoverCache.MatchResult;
import com.dreamscape.dreamplay.core.CoverCache.Mode;
import com.dreamscape.dreamplay.core.CoverCache.PutResult;
import com.dreamscape.dreamplay.core.CoverCache.Source;
import com.dreamscape.dreamplay.core.CoverCache.ValidateResult;

/** Self-contained tests incl. planted probes. Exit 1 on any failure. */
public final class CoverCacheTest {
    static int passed = 0, failed = 0;
    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
    static final String H1 = "0123456789abcdef0123456789abcdef";
    static final String H2 = "fedcba9876543210fedcba9876543210";
    static final String H3 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    public static void main(String[] args) {
        // Basic store / accounting / caps validation
        CoverCache c = new CoverCache(1000, 3);
        check("put-store", c.put("g1", "Alpha", H1, Source.STORE, 400, false) == PutResult.STORED);
        check("put-offline", c.put("g2", "Beta", H2, Source.OFFLINE, 300, false) == PutResult.STORED);
        check("total-bytes", c.totalBytes() == 700 && c.size() == 2 && !c.overCap());
        check("bytes-per-source", c.bytesForSource(Source.STORE) == 400
                && c.bytesForSource(Source.USER) == 0);
        check("reject-too-large-single", c.put("gx", "Huge", H1, Source.STORE, 1001, false)
                == PutResult.REJECTED_TOO_LARGE);
        check("reject-bad-hash", c.put("gx", "Bad", "not-hex!", Source.STORE, 10, false)
                == PutResult.REJECTED_INVALID);
        check("reject-negative-size", c.put("gx", "Bad", H1, Source.STORE, -1, false)
                == PutResult.REJECTED_INVALID);
        check("hash-case-normalized", c.put("g3", "Gamma", H3.toUpperCase(), Source.USER, 100, false)
                == PutResult.STORED && c.get("g3").coverHash.equals(H3));

        // PLANTED: store cover must not silently overwrite a user cover
        check("PLANTED-no-silent-overwrite-user", c.put("g3", "Gamma", H1, Source.STORE, 100, false)
                == PutResult.NEEDS_CONFIRM_OVERWRITE_USER
                && c.get("g3").source == Source.USER);
        check("overwrite-user-with-confirm", c.put("g3", "Gamma", H1, Source.STORE, 100, true)
                == PutResult.STORED && c.get("g3").source == Source.STORE);

        // Hash-mismatch invalidation
        check("validate-ok", c.validate("g1", H1.toUpperCase()) == ValidateResult.OK);
        check("PLANTED-hash-mismatch-invalidates",
                c.validate("g1", H2) == ValidateResult.INVALIDATED_HASH_MISMATCH
                        && c.get("g1") == null && c.access("g1") == null);
        check("validate-absent", c.validate("nope", H1) == ValidateResult.ABSENT);

        // LRU eviction plan: oldest non-user first, user protected
        CoverCache lru = new CoverCache(1000, 10);
        lru.put("u1", "User Game", H1, Source.USER, 600, false);   // oldest, protected
        lru.put("s1", "Store One", H1, Source.STORE, 300, false);
        lru.put("s2", "Store Two", H2, Source.STORE, 300, false); // total 1200 > cap
        lru.access("s1"); // s2 now least-recently-used non-user
        EvictionPlan plan = lru.evictionPlan();
        check("lru-plan-auto-oldest-nonuser", plan.autoEvictGameIds.equals(java.util.List.of("s2")));
        check("PLANTED-user-not-in-auto-evict", !plan.autoEvictGameIds.contains("u1")
                && plan.protectedUserGameIds.isEmpty() && !plan.needsUserConfirm());
        check("apply-eviction", lru.applyEviction(plan, false)
                && lru.get("s2") == null && lru.get("u1") != null && !lru.overCap());

        // Eviction needing user covers: confirm required, refusal evicts nothing
        CoverCache tight = new CoverCache(500, 10);
        tight.put("u1", "Mine", H1, Source.USER, 400, false);
        tight.put("u2", "Mine Two", H2, Source.USER, 400, false); // 800 > 500, all user
        EvictionPlan tp = tight.evictionPlan();
        check("user-only-overcap-plan-protected", tp.autoEvictGameIds.isEmpty()
                && tp.protectedUserGameIds.equals(java.util.List.of("u1"))
                && tp.needsUserConfirm());
        check("PLANTED-apply-without-confirm-refuses",
                !tight.applyEviction(tp, false) && tight.size() == 2);
        check("apply-with-confirm", tight.applyEviction(tp, true)
                && tight.get("u1") == null && !tight.overCap());

        // Entry-count cap also drives eviction
        CoverCache cnt = new CoverCache(1_000_000, 2);
        cnt.put("a", "A", H1, Source.OFFLINE, 1, false);
        cnt.put("b", "B", H1, Source.OFFLINE, 1, false);
        cnt.put("d", "D", H1, Source.OFFLINE, 1, false);
        check("count-cap-eviction", cnt.overCap()
                && cnt.evictionPlan().autoEvictGameIds.equals(java.util.List.of("a")));

        // Stale plan invalidation
        CoverCache st = new CoverCache(100, 10);
        st.put("a", "A", H1, Source.STORE, 80, false);
        st.put("b", "B", H1, Source.STORE, 80, false);
        EvictionPlan sp = st.evictionPlan();
        st.access("a"); // mutation makes plan stale
        check("PLANTED-stale-eviction-plan-refused", !st.applyEviction(sp, true)
                && st.size() == 2);

        // Offline-first fetch plans
        CoverCache f = new CoverCache(1000, 10);
        FetchPlan store = f.planFetch("g9", "Store Game", Source.STORE);
        check("store-fetch-needs-network-and-confirm",
                store.networkNeeded && store.requiresUserConfirm);
        check("PLANTED-external-fetch-without-confirm-blocked",
                f.executeFetchPlan(store, false) == FetchState.BLOCKED_NEEDS_CONFIRM);
        check("external-fetch-confirmed-ready",
                f.executeFetchPlan(store, true) == FetchState.READY_CONFIRMED);
        FetchPlan off = f.planFetch("g9", "Store Game", Source.OFFLINE);
        check("offline-fetch-no-network-no-confirm",
                !off.networkNeeded && !off.requiresUserConfirm
                        && f.executeFetchPlan(off, false) == FetchState.READY_NO_NETWORK);
        FetchPlan usr = f.planFetch("g9", "Store Game", Source.USER);
        check("user-fetch-no-network",
                f.executeFetchPlan(usr, false) == FetchState.READY_NO_NETWORK);

        // Title normalization + ambiguous match requires user choice
        check("normalize-case-punct-the",
                CoverCache.normalizeTitle("The Witcher 3: Wild-Hunt!")
                        .equals("witcher 3 wild hunt"));
        check("normalize-diacritics-ampersand",
                CoverCache.normalizeTitle("Pokémon & Friends").equals("pokemon and friends"));
        check("normalize-edition-suffix",
                CoverCache.normalizeTitle("Alpha: Definitive Edition").equals("alpha"));
        CoverCache m = new CoverCache(10000, 10);
        m.put("game-1998", "Alpha", H1, Source.OFFLINE, 10, false);
        m.put("game-2024", "Alpha: Definitive Edition", H2, Source.STORE, 10, false);
        m.put("game-other", "Beta", H3, Source.STORE, 10, false);
        MatchResult amb = m.matchTitle("ALPHA");
        check("PLANTED-ambiguous-not-merged",
                amb.kind == MatchKind.AMBIGUOUS_NEEDS_USER_CHOICE
                        && amb.candidateGameIds.equals(
                                java.util.List.of("game-1998", "game-2024"))
                        && m.size() == 3); // both distinct games still cached
        check("ambiguous-user-choice", amb.choose("game-2024").equals("game-2024"));
        boolean threw = false;
        try { amb.choose("game-other"); } catch (IllegalArgumentException e) { threw = true; }
        check("PLANTED-choice-outside-candidates-rejected", threw);
        check("unique-match", m.matchTitle("beta").kind == MatchKind.UNIQUE);
        check("no-match", m.matchTitle("zzz").kind == MatchKind.NONE);

        // Simple vs Pro
        CoverCache sp2 = new CoverCache(1000, 10);
        sp2.put("u1", "Mine", H1, Source.USER, 100, false);
        sp2.put("s1", "Store", H2, Source.STORE, 200, false);
        check("simple-note-plain", sp2.simpleView().storageNote.contains("300 of 1000")
                && sp2.simpleView().storageNote.contains("automatically")
                && sp2.simpleView().coverCount == 2);
        check("PLANTED-simple-no-per-source-control",
                !sp2.setSourceEnabled(Source.STORE, false)
                        && sp2.isSourceEnabled(Source.STORE));
        check("PLANTED-simple-no-clear-plan", sp2.clearCachePlan(null) == null);
        sp2.setMode(Mode.PRO);
        check("pro-disable-source", sp2.setSourceEnabled(Source.STORE, false)
                && sp2.put("s2", "New", H1, Source.STORE, 10, false)
                        == PutResult.REJECTED_SOURCE_DISABLED
                && sp2.executeFetchPlan(sp2.planFetch("s2", "New", Source.STORE), true)
                        == FetchState.BLOCKED_SOURCE_DISABLED);
        sp2.setSourceEnabled(Source.STORE, true);
        ClearPlan clearStore = sp2.clearCachePlan(Source.STORE);
        check("pro-clear-store-plan", clearStore.gameIds.equals(java.util.List.of("s1"))
                && !clearStore.needsUserConfirm() && clearStore.bytesToFree == 200);
        ClearPlan clearAll = sp2.clearCachePlan(null);
        check("pro-clear-all-needs-user-confirm", clearAll.needsUserConfirm()
                && clearAll.userGameIds.equals(java.util.List.of("u1")));
        check("PLANTED-clear-user-without-confirm-refuses",
                !sp2.applyClear(clearAll, false) && sp2.size() == 2);
        check("clear-store-applies-user-kept",
                sp2.applyClear(sp2.clearCachePlan(Source.STORE), false)
                        && sp2.get("s1") == null && sp2.get("u1") != null);
        ClearPlan staleClear = sp2.clearCachePlan(null);
        sp2.put("s9", "Later", H1, Source.STORE, 10, false);
        check("PLANTED-stale-clear-plan-refused",
                !sp2.applyClear(staleClear, true) && sp2.get("u1") != null);

        // Saturating accounting (no overflow wrap to negative)
        CoverCache big = new CoverCache(Long.MAX_VALUE, 10);
        big.put("a", "A", H1, Source.OFFLINE, Long.MAX_VALUE - 1, false);
        big.put("b", "B", H1, Source.OFFLINE, Long.MAX_VALUE - 1, false);
        check("PLANTED-overflow-saturates", big.totalBytes() == Long.MAX_VALUE
                && big.totalBytes() > 0);

        System.out.println("RESULT passed=" + passed + " failed=" + failed
                + " total=" + (passed + failed));
        if (failed > 0) System.exit(1);
    }
}
