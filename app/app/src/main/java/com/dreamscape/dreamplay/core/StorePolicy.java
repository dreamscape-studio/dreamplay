package com.dreamscape.dreamplay.core;

import java.util.Objects;

/**
 * What DreamPlay may do with each store. This is policy, enforced in code,
 * not a settings toggle the user can talk their way around:
 *
 * <ul>
 *   <li><b>GOG</b> — offline import only. The user obtains DRM-free installers
 *       through GOG themselves and imports the files. DreamPlay does not
 *       download from GOG and never sees a GOG password.</li>
 *   <li><b>Epic</b> — conditional. Import is allowed only while the
 *       kill-switch is off <i>and</i> the user has acknowledged the warning
 *       (third-party Epic clients operate outside Epic's official launcher;
 *       account risk is the user's to accept explicitly, every install of
 *       DreamPlay, never pre-ticked). Flipping the kill-switch denies Epic
 *       immediately, acknowledgement or not.</li>
 *   <li><b>Steam</b> — official display only. Owned Steam games may be
 *       listed (via official means); DreamPlay does not import, download,
 *       launch through, or sync saves with Steam.</li>
 *   <li><b>Amazon / Nile / Steam Cloud direct</b> — excluded entirely.
 *       Every action is denied, including display.</li>
 *   <li><b>Local files</b> — the user's own Windows/Linux installs: allowed.</li>
 * </ul>
 *
 * Credentials rule for every store: DreamPlay never stores a store password.
 */
public final class StorePolicy {

    public enum Store { LOCAL, GOG, EPIC, STEAM, AMAZON, NILE, STEAM_CLOUD }

    public enum Action {
        DISPLAY_OWNED, IMPORT_OFFLINE_FILES, DOWNLOAD_FROM_STORE,
        LAUNCH_VIA_STORE, SYNC_SAVES_WITH_STORE
    }

    public enum Capability {
        ALLOWED, CONDITIONAL, OFFICIAL_DISPLAY_ONLY, EXCLUDED
    }

    /** One policy answer. Denials always carry a plain-language reason. */
    public record Decision(boolean allowed, Capability capability, String reason,
                           String warning, boolean requiresAcknowledgement) {
        static Decision allow(Capability c, String reason) {
            return new Decision(true, c, reason, "", false);
        }
        static Decision deny(Capability c, String reason) {
            return new Decision(false, c, reason, "", false);
        }
    }

    public static final String EPIC_WARNING =
            "Epic import uses an unofficial route outside the Epic Games Launcher. "
            + "Epic may change or block it, and using it can put your Epic account at risk. "
            + "Only continue with games you own, and only if you accept that risk.";

    private final boolean epicKillSwitch;

    /** @param epicKillSwitch when true, all Epic actions are denied at once. */
    public StorePolicy(boolean epicKillSwitch) {
        this.epicKillSwitch = epicKillSwitch;
    }

    public boolean epicKillSwitch() { return epicKillSwitch; }

    public Capability capabilityOf(Store store) {
        Objects.requireNonNull(store, "store");
        return switch (store) {
            case LOCAL, GOG -> Capability.ALLOWED;
            case EPIC -> Capability.CONDITIONAL;
            case STEAM -> Capability.OFFICIAL_DISPLAY_ONLY;
            case AMAZON, NILE, STEAM_CLOUD -> Capability.EXCLUDED;
        };
    }

    /**
     * @param userAcknowledgedWarning true only if the user has just accepted
     *        the Epic warning in the UI; ignored for other stores.
     */
    public Decision evaluate(Store store, Action action, boolean userAcknowledgedWarning) {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(action, "action");
        return switch (store) {
            case LOCAL -> Decision.allow(Capability.ALLOWED,
                    "Your own local game files are always allowed.");
            case GOG -> switch (action) {
                case DISPLAY_OWNED, IMPORT_OFFLINE_FILES -> Decision.allow(Capability.ALLOWED,
                        "GOG offline import: bring installer files you downloaded from GOG yourself.");
                case DOWNLOAD_FROM_STORE, LAUNCH_VIA_STORE, SYNC_SAVES_WITH_STORE ->
                        Decision.deny(Capability.ALLOWED,
                                "DreamPlay does not connect to GOG. Download from GOG yourself, "
                                + "then import the offline installer files.");
            };
            case EPIC -> {
                if (epicKillSwitch)
                    yield Decision.deny(Capability.CONDITIONAL,
                            "Epic import is currently switched off in DreamPlay. "
                            + "Your already-imported games keep working offline.");
                if (action == Action.SYNC_SAVES_WITH_STORE || action == Action.LAUNCH_VIA_STORE)
                    yield Decision.deny(Capability.CONDITIONAL,
                            "DreamPlay never launches through or syncs saves with Epic.");
                if (!userAcknowledgedWarning)
                    yield new Decision(false, Capability.CONDITIONAL,
                            "Epic import needs your explicit acknowledgement first.",
                            EPIC_WARNING, true);
                yield new Decision(true, Capability.CONDITIONAL,
                        "Epic import allowed after acknowledgement; owned games only.",
                        EPIC_WARNING, true);
            }
            case STEAM -> action == Action.DISPLAY_OWNED
                    ? Decision.allow(Capability.OFFICIAL_DISPLAY_ONLY,
                            "Steam games you own can be shown in your library.")
                    : Decision.deny(Capability.OFFICIAL_DISPLAY_ONLY,
                            "Steam is display-only in DreamPlay: no import, download, "
                            + "launch, or save sync. Use Steam itself for those.");
            case AMAZON, NILE, STEAM_CLOUD -> Decision.deny(Capability.EXCLUDED,
                    store + " is not supported in DreamPlay.");
        };
    }

    /** Hard rule, every store, no exceptions: passwords are never stored. */
    public boolean mayStoreStorePassword(Store store) {
        Objects.requireNonNull(store, "store");
        return false;
    }
}
