package com.dreamscape.dreamplay.core;
import java.time.LocalDate;
import java.util.List;

/** Planted-check harness: every check can fail; count printed at end. */
public final class ScreenshotGalleryTest {
    private static int checks = 0;

    private static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }
    private static void expectThrow(Runnable r, String name) {
        checks++;
        try { r.run(); } catch (RuntimeException expected) { return; }
        throw new AssertionError("FAIL (no throw): " + name);
    }
    private static String hash(char c) { return String.valueOf(c).repeat(64); }

    public static void main(String[] args) {
        // Timestamps: 2026-12-30T23:59:59Z and 2026-12-31T00:00:01Z (UTC boundary)
        long dec30late = 1798675199000L;   // verified below via dateUtc checks
        long dec31early = dec30late + 2000L;
        long dec31noon = dec31early + 12L * 3600 * 1000;

        ScreenshotGallery g = new ScreenshotGallery(10_000);
        var a = new ScreenshotGallery.Entry("s1", "gameA", dec30late, 1000, hash('a'));
        var b = new ScreenshotGallery.Entry("s2", "gameA", dec31noon, 2000, hash('b'));
        var c = new ScreenshotGallery.Entry("s3", "gameB", dec31early, 3000, hash('c'));
        var d = new ScreenshotGallery.Entry("s4", "gameB", dec31noon, 500, hash('d'));
        g.add(a); g.add(b); g.add(c); g.add(d);

        // Entry validation (planted negatives)
        expectThrow(() -> new ScreenshotGallery.Entry("x", "g", 0, 10, "XYZ"), "bad hash rejected");
        expectThrow(() -> new ScreenshotGallery.Entry("x", "g", 0, 0, hash('e')), "zero size rejected");
        expectThrow(() -> new ScreenshotGallery.Entry(" ", "g", 0, 10, hash('e')), "blank id rejected");
        expectThrow(() -> new ScreenshotGallery.Entry("x", "g", -1, 10, hash('e')), "negative ts rejected");
        expectThrow(() -> g.add(new ScreenshotGallery.Entry("s1", "gameA", 0, 10, hash('e'))), "dup id rejected");
        expectThrow(() -> g.add(new ScreenshotGallery.Entry("s9", "gameA", 0, 10, hash('a'))), "dup hash rejected");
        check(g.size() == 4, "size 4 after rejected adds");

        // Simple browse: newest first, tie-break by id (s2 before s4 at same ts)
        check(g.browse(0, 10).stream().map(ScreenshotGallery.Entry::id).toList()
                .equals(List.of("s2", "s4", "s3", "s1")), "browse newest-first order");
        check(g.browse(2, 1).get(0).id().equals("s3"), "browse pagination");
        check(g.browse(99, 5).isEmpty(), "browse past end empty");
        expectThrow(() -> g.browse(-1, 5), "browse negative offset rejected");
        expectThrow(() -> g.browse(0, 0), "browse zero limit rejected");

        // Favorites
        check(g.toggleFavorite("s1"), "toggle fav on");
        check(!g.toggleFavorite("s1"), "toggle fav off");
        g.setFavorite("s1", true); g.setFavorite("s3", true);
        check(g.isFavorite("s1") && g.isFavorite("s3") && !g.isFavorite("s2"), "favorite flags");
        check(g.favorites().stream().map(ScreenshotGallery.Entry::id).toList()
                .equals(List.of("s3", "s1")), "favorites newest-first");
        expectThrow(() -> g.toggleFavorite("nope"), "favorite unknown rejected");

        // Grouping by game and by UTC date
        check(g.groupByGame().keySet().stream().toList().equals(List.of("gameA", "gameB")), "groupByGame keys");
        check(g.groupByGame().get("gameA").size() == 2, "groupByGame sizes");
        check(a.dateUtc().equals(LocalDate.of(2026, 12, 30)), "UTC date before midnight: " + a.dateUtc());
        check(c.dateUtc().equals(LocalDate.of(2026, 12, 31)), "UTC date after midnight: " + c.dateUtc());
        check(g.groupByDate().keySet().stream().toList()
                .equals(List.of(LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 30))),
                "groupByDate newest date first");
        check(g.groupByDate().get(LocalDate.of(2026, 12, 31)).size() == 3, "groupByDate count");

        // Storage accounting
        check(g.totalBytes() == 6500, "totalBytes 6500");
        check(g.remainingBytes() == 3500, "remaining 3500");
        check(g.usageBasisPoints() == 6500, "usage 6500bp");
        check(g.bytesByGame().get("gameA") == 3000 && g.bytesByGame().get("gameB") == 3500, "bytesByGame");
        check(g.largest(2).stream().map(ScreenshotGallery.Entry::id).toList()
                .equals(List.of("s3", "s2")), "largest order");
        check(g.wouldExceed(3501) && !g.wouldExceed(3500), "wouldExceed boundary");
        expectThrow(() -> g.add(new ScreenshotGallery.Entry("s5", "gameA", dec31noon, 3501, hash('e'))),
                "add over cap rejected");
        check(g.size() == 4, "over-cap add changed nothing");

        // Eviction suggestions: oldest non-favorites only, deletes nothing
        var sugg = g.evictionSuggestions(2500);
        check(sugg.stream().map(ScreenshotGallery.Entry::id).toList().equals(List.of("s2", "s4")),
                "eviction oldest non-fav (s1/s3 are fav, skipped): " + sugg);
        check(g.size() == 4, "eviction suggestion deleted nothing");
        check(g.evictionSuggestions(0).isEmpty(), "eviction zero empty");

        // Lowering cap: overCap flagged, nothing auto-deleted
        g.setCapBytes(6000);
        check(g.overCap() && g.remainingBytes() == 0 && g.size() == 4, "lowered cap: over, no auto-delete");
        check(g.usageBasisPoints() == 10833, "usage >100% in bp: " + g.usageBasisPoints());
        g.setCapBytes(10_000);
        check(!g.overCap(), "cap restored");

        // Pro filters + export
        check(g.filter(new ScreenshotGallery.Filter("gameB", -1, -1, false, -1, -1, null)).size() == 2,
                "filter by game");
        check(g.filter(new ScreenshotGallery.Filter(null, -1, -1, true, -1, -1, null)).size() == 2,
                "filter favoritesOnly");
        check(g.filter(new ScreenshotGallery.Filter(null, dec31early, dec31noon, false, -1, -1, null)).size() == 3,
                "filter date range inclusive");
        check(g.filter(new ScreenshotGallery.Filter(null, -1, -1, false, 1000, 2000, null))
                .stream().map(ScreenshotGallery.Entry::id).toList().equals(List.of("s2", "s1")),
                "filter size range");
        check(g.filter(new ScreenshotGallery.Filter(null, -1, -1, false, -1, -1, "cc")).size() == 1,
                "filter hash prefix");
        expectThrow(() -> new ScreenshotGallery.Filter(null, 10, 5, false, -1, -1, null), "filter from>to rejected");
        String export = g.exportList(ScreenshotGallery.Filter.all());
        check(export.startsWith("# screenshots count=4 totalBytes=6500\n"), "export header");
        check(export.lines().count() == 5, "export line count");
        check(export.contains("s1|gameA|" + dec30late + "|1000|" + hash('a') + "|fav"), "export fav row");
        check(export.equals(g.exportList(ScreenshotGallery.Filter.all())), "export deterministic");

        // Share: never auto; explicit per-share confirm bound to hash
        long now = dec31noon;
        var plan = g.requestShare("s2", "chat-app", now);
        check(!plan.readyToShare() && plan.status() == ScreenshotGallery.ShareStatus.AWAITING_CONFIRM,
                "share plan not ready before confirm (no auto-share)");
        expectThrow(() -> g.confirmShare(plan.planId(), false, hash('b'), now),
                "share without explicit confirm rejected");
        check(!plan.readyToShare(), "still not ready after unconfirmed attempt");
        g.confirmShare(plan.planId(), true, hash('b'), now + 1000);
        check(plan.readyToShare(), "share ready only after explicit confirm");
        expectThrow(() -> g.confirmShare(plan.planId(), true, hash('b'), now + 2000),
                "share confirm single-use");

        var wrongHash = g.requestShare("s4", "chat-app", now);
        expectThrow(() -> g.confirmShare(wrongHash.planId(), true, hash('a'), now),
                "share wrong-hash confirm rejected");
        check(wrongHash.status() == ScreenshotGallery.ShareStatus.INVALIDATED, "wrong hash invalidates plan");

        var stale = g.requestShare("s4", "chat-app", now);
        expectThrow(() -> g.confirmShare(stale.planId(), true, hash('d'),
                now + ScreenshotGallery.SHARE_CONFIRM_WINDOW_MS + 1), "share expired confirm rejected");
        check(stale.status() == ScreenshotGallery.ShareStatus.EXPIRED, "expired status");

        var cancelled = g.requestShare("s4", "chat-app", now);
        g.cancelShare(cancelled.planId());
        expectThrow(() -> g.confirmShare(cancelled.planId(), true, hash('d'), now),
                "cancelled share cannot confirm");
        expectThrow(() -> g.requestShare("s4", " ", now), "share blank target rejected");
        expectThrow(() -> g.requestShare("nope", "chat-app", now), "share unknown entry rejected");

        // Delete: token bound to entry+hash; favorites need separate confirm
        var bulkFav = g.requestDelete(List.of("s2", "s1")); // s1 is favorite
        check(bulkFav.includesFavorites() && bulkFav.totalBytes() == 3000, "bulk plan flags favorites");
        check(g.size() == 4, "delete plan creation deletes nothing");
        expectThrow(() -> g.confirmDelete(bulkFav.token(), true, false),
                "bulk delete incl. favorite without separate confirm rejected");
        check(g.size() == 4, "rejected bulk delete removed nothing");
        expectThrow(() -> g.confirmDelete(bulkFav.token(), false, true),
                "delete without explicit confirm rejected");
        expectThrow(() -> g.confirmDelete("DEL-00000000000000000000000000000000", true, true),
                "tampered/unknown token rejected");
        var res = g.confirmDelete(bulkFav.token(), true, true);
        check(res.removedIds().equals(List.of("s2", "s1")) && res.freedBytes() == 3000, "delete result");
        check(g.size() == 2 && !g.contains("s1") && !g.isFavorite("s1"), "entries + fav flag removed");
        expectThrow(() -> g.confirmDelete(bulkFav.token(), true, true), "delete token single-use");

        // Single non-favorite delete needs token+confirm only
        var single = g.requestDelete(List.of("s4"));
        check(!single.includesFavorites(), "single plan no favorites");
        check(g.confirmDelete(single.token(), true, false).freedBytes() == 500, "single delete freed");
        check(g.totalBytes() == 3000, "accounting after deletes");

        // Drift: plan made, entry deleted via another plan, first token must fail
        var drift = g.requestDelete(List.of("s3")); // s3 favorite
        var other = g.requestDelete(List.of("s3"));
        g.confirmDelete(other.token(), true, true);
        expectThrow(() -> g.confirmDelete(drift.token(), true, true),
                "stale token after entry gone rejected");
        check(g.size() == 0 && g.totalBytes() == 0, "gallery empty at end");

        expectThrow(() -> g.requestDelete(List.of()), "empty delete plan rejected");
        expectThrow(() -> new ScreenshotGallery(0), "zero cap rejected");

        System.out.println("ALL PASS checks=" + checks);
    }
}
