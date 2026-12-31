package com.dreamscape.dreamplay.core;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * DreamPlay disk-space guard / cleanup advisor — staging JVM model only.
 *
 * Plan-only: this model never deletes anything. Confirming a plan item only
 * records that the user confirmed that exact item at that exact size; a real
 * deleter (outside this model, not present here) would still have to re-check.
 * No Android APIs, no network, no credentials, no filesystem access.
 */
public final class DiskGuardModel {

    // ---- Model bounds (not product decisions) ----
    public static final long MAX_CAPACITY_BYTES = 16L << 40;      // 16 TiB
    public static final long MAX_ITEM_BYTES = 4L << 40;           // 4 TiB
    public static final long ACCOUNTING_CAP_BYTES = 16L << 40;    // totals saturate here
    public static final int MAX_ITEMS = 10_000;

    public enum Category {
        LOG(0, Tier.SAFE),
        SHADER_CACHE(1, Tier.SAFE),
        DOWNLOAD_CACHE(2, Tier.SAFE),
        BACKUP(3, Tier.CAUTION),
        SAVE(4, Tier.PROTECTED),
        CONTAINER(5, Tier.PROTECTED),
        GAME(6, Tier.PROTECTED);

        final int safetyRank;
        final Tier tier;
        Category(int safetyRank, Tier tier) { this.safetyRank = safetyRank; this.tier = tier; }
        public int safetyRank() { return safetyRank; }
        public Tier tier() { return tier; }
        /** Safe-tier items may appear in the one-tap safe-clean plan. */
        public boolean safeForSafePlan() { return tier == Tier.SAFE; }
        /** Everything else needs explicit per-item selection + confirm. */
        public boolean requiresExplicitPerItem() { return tier != Tier.SAFE; }
    }

    public enum Tier { SAFE, CAUTION, PROTECTED }
    public enum Mode { SIMPLE, PRO }
    public enum GuardState { OK, LOW, CRITICAL }
    public enum ConfirmResult {
        CONFIRMED_PLAN_ONLY, ALREADY_CONFIRMED, STALE_PLAN,
        TOKEN_MISMATCH, ITEM_NOT_IN_PLAN, FOREIGN_PLAN, MODE_FORBIDDEN
    }

    public record Item(String id, Category category, long sizeBytes) {}
    public record CategoryDetail(Category category, long totalBytes, int itemCount,
                                 boolean accountingCapped) {}
    public record Candidate(String id, Category category, Tier tier, long sizeBytes,
                            boolean requiresExplicitPerItem) {}
    /** Simple surface: plain warning + safe-clean affordance only. No ids, no categories. */
    public record SimpleView(GuardState state, String plainWarning,
                             boolean safeCleanAvailable, long safeReclaimableBytes) {}
    public record ProView(GuardState state, long capacityBytes, long reportedFreeBytes,
                          long usedBytes, boolean accountingCapped,
                          Map<Category, CategoryDetail> perCategory,
                          long bytesToFreeToReturnToOk, boolean safePlanSufficient) {}

    public record PlanItem(String id, Category category, Tier tier, long sizeBytes,
                           boolean requiresExplicitPerItem, String confirmToken) {}

    /** Immutable snapshot plan. Confirming never mutates the inventory. */
    public static final class CleanupPlan {
        private final long ownerInstance;
        private final long inventoryVersion;
        private final boolean explicitPlan;
        private final List<PlanItem> items;
        private final long totalReclaimableBytes;
        private final boolean totalCapped;
        private final Set<String> confirmedIds = new HashSet<>();

        private CleanupPlan(long ownerInstance, long inventoryVersion, boolean explicitPlan,
                            List<PlanItem> items, long totalReclaimableBytes, boolean totalCapped) {
            this.ownerInstance = ownerInstance;
            this.inventoryVersion = inventoryVersion;
            this.explicitPlan = explicitPlan;
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.totalReclaimableBytes = totalReclaimableBytes;
            this.totalCapped = totalCapped;
        }
        public List<PlanItem> items() { return items; }
        public boolean explicitPlan() { return explicitPlan; }
        public long totalReclaimableBytes() { return totalReclaimableBytes; }
        public boolean totalCapped() { return totalCapped; }
        public long inventoryVersion() { return inventoryVersion; }
        public int confirmedCount() { return confirmedIds.size(); }
        public boolean allConfirmed() { return confirmedIds.size() == items.size(); }
        /** Projected free space if a real deleter later removed every item. Saturating. */
        public long projectedFreeBytes(long currentFreeBytes, long capacityBytes) {
            long sum = saturatingAdd(Math.max(0, currentFreeBytes), totalReclaimableBytes,
                                     ACCOUNTING_CAP_BYTES);
            return Math.min(sum, Math.max(0, capacityBytes));
        }
    }

    private static final AtomicLong NEXT_INSTANCE = new AtomicLong(1);
    private final long instanceId = NEXT_INSTANCE.getAndIncrement();

    private final Mode[] modeHolder; // single-cell so setMode stays explicit
    private final long capacityBytes;
    private final long lowEnterBytes;
    private final long criticalEnterBytes;
    private final long hysteresisBytes;
    private final Map<String, Item> items = new LinkedHashMap<>();
    private long inventoryVersion = 0;
    private long reportedFreeBytes;
    private GuardState state;

    public DiskGuardModel(Mode mode, long capacityBytes, long lowEnterBytes,
                          long criticalEnterBytes, long hysteresisBytes) {
        if (mode == null) throw new IllegalArgumentException("mode null");
        if (capacityBytes <= 0 || capacityBytes > MAX_CAPACITY_BYTES)
            throw new IllegalArgumentException("capacity out of model bounds");
        if (criticalEnterBytes <= 0 || criticalEnterBytes >= lowEnterBytes)
            throw new IllegalArgumentException("need 0 < critical < low");
        if (hysteresisBytes <= 0) throw new IllegalArgumentException("hysteresis must be > 0");
        // Exit thresholds must be reachable and ordered: critical+hyst < low+hyst <= capacity,
        // and leaving CRITICAL must not skip straight past the LOW exit band.
        if (criticalEnterBytes + hysteresisBytes >= lowEnterBytes)
            throw new IllegalArgumentException("critical+hysteresis must stay below low");
        if (lowEnterBytes + hysteresisBytes > capacityBytes)
            throw new IllegalArgumentException("low+hysteresis exceeds capacity");
        this.modeHolder = new Mode[]{mode};
        this.capacityBytes = capacityBytes;
        this.lowEnterBytes = lowEnterBytes;
        this.criticalEnterBytes = criticalEnterBytes;
        this.hysteresisBytes = hysteresisBytes;
        this.reportedFreeBytes = capacityBytes;
        this.state = GuardState.OK;
    }

    /** Default thresholds: low=10% (clamped), critical=3% (clamped), hysteresis=2% (clamped). */
    public static DiskGuardModel withDefaults(Mode mode, long capacityBytes) {
        long gib = 1L << 30, mib = 1L << 20;
        long low = clamp(capacityBytes / 10, 512 * mib, 8 * gib);
        long critical = clamp(capacityBytes * 3 / 100, 128 * mib, 2 * gib);
        long hyst = clamp(capacityBytes * 2 / 100, 64 * mib, 1 * gib);
        // Constructor re-validates ordering; tiny capacities are refused there.
        return new DiskGuardModel(mode, capacityBytes, low, critical, hyst);
    }

    private static long clamp(long v, long lo, long hi) { return Math.max(lo, Math.min(hi, v)); }

    static long saturatingAdd(long a, long b, long cap) {
        if (a >= cap || b >= cap || a > cap - b) return cap;
        return a + b;
    }

    // ---- Inventory (modelling only; removeFromInventory is not deletion) ----

    private static void validateId(String id) {
        if (id == null || id.isEmpty() || id.length() > 64)
            throw new IllegalArgumentException("bad id length");
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            if (!ok) throw new IllegalArgumentException("bad id charset");
        }
        if (id.contains("..") || id.startsWith(".") || id.endsWith("."))
            throw new IllegalArgumentException("bad id shape");
    }

    private static void validateSize(long sizeBytes) {
        if (sizeBytes < 0 || sizeBytes > MAX_ITEM_BYTES)
            throw new IllegalArgumentException("size out of model bounds");
    }

    public void addItem(String id, Category category, long sizeBytes) {
        validateId(id);
        if (category == null) throw new IllegalArgumentException("category null (unknown never auto-cleaned)");
        validateSize(sizeBytes);
        if (items.containsKey(id)) throw new IllegalArgumentException("duplicate id");
        if (items.size() >= MAX_ITEMS) throw new IllegalStateException("item cap reached");
        items.put(id, new Item(id, category, sizeBytes));
        inventoryVersion++;
    }

    public boolean removeFromInventory(String id) {
        if (items.remove(id) == null) return false;
        inventoryVersion++;
        return true;
    }

    /** Same-size resize is a no-op and does not invalidate plans. */
    public void resizeItem(String id, long newSizeBytes) {
        validateSize(newSizeBytes);
        Item old = items.get(id);
        if (old == null) throw new IllegalArgumentException("unknown id");
        if (old.sizeBytes() == newSizeBytes) return;
        items.put(id, new Item(id, old.category(), newSizeBytes));
        inventoryVersion++;
    }

    public Item item(String id) { return items.get(id); }
    public int itemCount() { return items.size(); }
    public long inventoryVersion() { return inventoryVersion; }
    public Mode mode() { return modeHolder[0]; }
    public void setMode(Mode mode) {
        if (mode == null) throw new IllegalArgumentException("mode null");
        modeHolder[0] = mode;
    }

    // ---- Accounting (saturating, capped, never wraps) ----

    public long categoryTotalBytes(Category category) {
        long total = 0;
        for (Item it : items.values())
            if (it.category() == category)
                total = saturatingAdd(total, it.sizeBytes(), ACCOUNTING_CAP_BYTES);
        return total;
    }

    public boolean categoryAccountingCapped(Category category) {
        long raw = 0;
        for (Item it : items.values()) {
            if (it.category() != category) continue;
            if (raw > ACCOUNTING_CAP_BYTES - it.sizeBytes()) return true;
            raw += it.sizeBytes();
        }
        return false;
    }

    public long usedBytes() {
        long total = 0;
        for (Item it : items.values())
            total = saturatingAdd(total, it.sizeBytes(), ACCOUNTING_CAP_BYTES);
        return total;
    }

    public boolean accountingCapped() {
        long raw = 0;
        for (Item it : items.values()) {
            if (raw > ACCOUNTING_CAP_BYTES - it.sizeBytes()) return true;
            raw += it.sizeBytes();
        }
        return false;
    }

    // ---- Guard state with hysteresis ----

    /**
     * Feed the device-reported free space (other apps count too, so this is an
     * input, not derived from inventory). Returns the new state.
     * Entering LOW/CRITICAL is immediate; leaving requires free to clear the
     * enter threshold plus the hysteresis band, so the warning cannot flap.
     */
    public GuardState refreshFreeSpace(long freeBytes) {
        if (freeBytes < 0 || freeBytes > capacityBytes)
            throw new IllegalArgumentException("reported free out of range");
        reportedFreeBytes = freeBytes;
        if (freeBytes < criticalEnterBytes) {
            state = GuardState.CRITICAL;
        } else if (state == GuardState.CRITICAL
                && freeBytes < criticalEnterBytes + hysteresisBytes) {
            state = GuardState.CRITICAL; // still inside exit band
        } else if (freeBytes < lowEnterBytes) {
            state = GuardState.LOW;
        } else if (state != GuardState.OK && freeBytes < lowEnterBytes + hysteresisBytes) {
            state = GuardState.LOW; // was LOW (or just left CRITICAL): hold until band clears
        } else {
            state = GuardState.OK;
        }
        return state;
    }

    public GuardState state() { return state; }
    public long reportedFreeBytes() { return reportedFreeBytes; }
    public long capacityBytes() { return capacityBytes; }
    public long lowEnterBytes() { return lowEnterBytes; }
    public long criticalEnterBytes() { return criticalEnterBytes; }
    public long hysteresisBytes() { return hysteresisBytes; }

    /** Extra free bytes needed to return to OK (must clear low + hysteresis). */
    public long bytesToFreeToReturnToOk() {
        if (state == GuardState.OK) return 0;
        long target = lowEnterBytes + hysteresisBytes;
        return Math.max(0, target - reportedFreeBytes);
    }

    // ---- Candidates, ranked by safety ----

    private static final Comparator<Item> RANKING =
            Comparator.comparingInt((Item i) -> i.category().safetyRank())
                    .thenComparing(Comparator.comparingLong(Item::sizeBytes).reversed())
                    .thenComparing(Item::id);

    /** All non-empty items ranked cache/log first, protected last. Pro detail. */
    public List<Candidate> candidates() {
        requirePro("candidates");
        List<Item> sorted = new ArrayList<>();
        for (Item it : items.values()) if (it.sizeBytes() > 0) sorted.add(it);
        sorted.sort(RANKING);
        List<Candidate> out = new ArrayList<>();
        for (Item it : sorted)
            out.add(new Candidate(it.id(), it.category(), it.category().tier(),
                    it.sizeBytes(), it.category().requiresExplicitPerItem()));
        return Collections.unmodifiableList(out);
    }

    public long safeReclaimableBytes() {
        long total = 0;
        for (Item it : items.values())
            if (it.category().safeForSafePlan())
                total = saturatingAdd(total, it.sizeBytes(), ACCOUNTING_CAP_BYTES);
        return total;
    }

    // ---- Plans (plan only; nothing is deleted here) ----

    private String confirmTokenFor(Item it) {
        String material = "diskguard-v1|" + instanceId + "|" + inventoryVersion
                + "|" + it.id() + "|" + it.category().name() + "|" + it.sizeBytes();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private CleanupPlan buildPlan(List<Item> chosen, boolean explicitPlan) {
        List<Item> sorted = new ArrayList<>(chosen);
        sorted.sort(RANKING);
        List<PlanItem> planItems = new ArrayList<>();
        long total = 0;
        boolean capped = false;
        for (Item it : sorted) {
            planItems.add(new PlanItem(it.id(), it.category(), it.category().tier(),
                    it.sizeBytes(), it.category().requiresExplicitPerItem(),
                    confirmTokenFor(it)));
            if (!capped && total > ACCOUNTING_CAP_BYTES - it.sizeBytes()) capped = true;
            total = saturatingAdd(total, it.sizeBytes(), ACCOUNTING_CAP_BYTES);
        }
        return new CleanupPlan(instanceId, inventoryVersion, explicitPlan, planItems, total, capped);
    }

    /**
     * The safe-clean plan: LOG / SHADER_CACHE / DOWNLOAD_CACHE only, ever.
     * Saves, containers, games and backups can never enter it. Available in
     * both modes; this is the only plan Simple can build.
     */
    public CleanupPlan buildSafePlan() {
        List<Item> chosen = new ArrayList<>();
        for (Item it : items.values())
            if (it.category().safeForSafePlan() && it.sizeBytes() > 0) chosen.add(it);
        return buildPlan(chosen, false);
    }

    /**
     * Pro-only explicit plan. Every item must be individually named by id —
     * there is deliberately no "include all protected" switch and no bulk
     * confirm. Protected/caution items are flagged requiresExplicitPerItem.
     */
    public CleanupPlan buildExplicitPlan(List<String> ids) {
        requirePro("buildExplicitPlan");
        if (ids == null || ids.isEmpty())
            throw new IllegalArgumentException("explicit plan needs at least one named item");
        Set<String> seen = new HashSet<>();
        List<Item> chosen = new ArrayList<>();
        for (String id : ids) {
            if (!seen.add(id)) throw new IllegalArgumentException("duplicate id in explicit plan");
            Item it = items.get(id);
            if (it == null) throw new IllegalArgumentException("unknown id in explicit plan");
            if (it.sizeBytes() == 0) throw new IllegalArgumentException("zero-size item cannot be planned");
            chosen.add(it);
        }
        return buildPlan(chosen, true);
    }

    /** A plan is stale the moment the inventory changes in any way. */
    public boolean isStale(CleanupPlan plan) {
        if (plan == null || plan.ownerInstance != instanceId) return true;
        if (plan.inventoryVersion != inventoryVersion) return true;
        for (PlanItem pi : plan.items) {
            Item now = items.get(pi.id());
            if (now == null || now.sizeBytes() != pi.sizeBytes()
                    || now.category() != pi.category()) return true;
        }
        return false;
    }

    /**
     * Confirm one plan item with its token (bound to item + category + size +
     * inventory version + this guard instance). Records confirmation only;
     * the inventory is untouched and nothing is deleted.
     */
    public ConfirmResult confirmItem(CleanupPlan plan, String itemId, String token) {
        if (plan == null || plan.ownerInstance != instanceId) return ConfirmResult.FOREIGN_PLAN;
        if (plan.explicitPlan && mode() != Mode.PRO) return ConfirmResult.MODE_FORBIDDEN;
        if (isStale(plan)) return ConfirmResult.STALE_PLAN;
        PlanItem found = null;
        for (PlanItem pi : plan.items) if (pi.id().equals(itemId)) { found = pi; break; }
        if (found == null) return ConfirmResult.ITEM_NOT_IN_PLAN;
        if (token == null || !MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8),
                found.confirmToken().getBytes(StandardCharsets.UTF_8)))
            return ConfirmResult.TOKEN_MISMATCH;
        if (!plan.confirmedIds.add(itemId)) return ConfirmResult.ALREADY_CONFIRMED;
        return ConfirmResult.CONFIRMED_PLAN_ONLY;
    }

    // ---- Views ----

    private void requirePro(String what) {
        if (mode() != Mode.PRO) throw new IllegalStateException(what + " is Pro only");
    }

    public SimpleView simpleView() {
        String warning = switch (state) {
            case OK -> "Storage is fine.";
            case LOW -> "Storage is getting low. Safe cleanup can free some space.";
            case CRITICAL -> "Storage is almost full. Safe cleanup is recommended now.";
        };
        long safe = safeReclaimableBytes();
        return new SimpleView(state, warning, safe > 0, safe);
    }

    public ProView proView() {
        requirePro("proView");
        Map<Category, CategoryDetail> per = new EnumMap<>(Category.class);
        Map<Category, Integer> counts = new HashMap<>();
        for (Item it : items.values()) counts.merge(it.category(), 1, Integer::sum);
        for (Category c : Category.values())
            per.put(c, new CategoryDetail(c, categoryTotalBytes(c),
                    counts.getOrDefault(c, 0), categoryAccountingCapped(c)));
        long need = bytesToFreeToReturnToOk();
        return new ProView(state, capacityBytes, reportedFreeBytes, usedBytes(),
                accountingCapped(), Collections.unmodifiableMap(per),
                need, safeReclaimableBytes() >= need);
    }
}
