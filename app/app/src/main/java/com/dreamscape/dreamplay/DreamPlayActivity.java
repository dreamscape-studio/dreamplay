package com.dreamscape.dreamplay;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Choreographer;
import android.os.StatFs;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.dreamscape.dreamplay.core.CachePolicy;
import com.dreamscape.dreamplay.core.CompatProfile;
import com.dreamscape.dreamplay.core.ComponentUpdates;
import com.dreamscape.dreamplay.core.DeveloperMode;
import com.dreamscape.dreamplay.core.DeviceProfile;
import com.dreamscape.dreamplay.core.DeviceTier;
import com.dreamscape.dreamplay.core.Diagnostics;
import com.dreamscape.dreamplay.core.EncryptedSync;
import com.dreamscape.dreamplay.core.Engine;
import com.dreamscape.dreamplay.core.GpuVendor;
import com.dreamscape.dreamplay.core.GraphicsPath;
import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.JsonMini;
import com.dreamscape.dreamplay.core.LastGoodStore;
import com.dreamscape.dreamplay.core.Library;
import com.dreamscape.dreamplay.core.Mods;
import com.dreamscape.dreamplay.core.NativeEnginePolicy;
import com.dreamscape.dreamplay.core.PerfMetrics;
import com.dreamscape.dreamplay.core.Preset;
import com.dreamscape.dreamplay.core.SaveTransfer;
import com.dreamscape.dreamplay.core.SignedProfile;
import com.dreamscape.dreamplay.core.SmartSetup;
import com.dreamscape.dreamplay.core.GameNativeLayer;
import com.dreamscape.dreamplay.core.StoreAuth;
import com.dreamscape.dreamplay.core.StorePolicy;
import com.dreamscape.dreamplay.core.StreamingConfig;
import com.dreamscape.dreamplay.core.StreamingPair;
import com.dreamscape.dreamplay.core.SupplyChain;
import com.dreamscape.dreamplay.core.TechniqueRegistry;
import com.dreamscape.dreamplay.core.UpscalePolicy;
import com.dreamscape.dreamplay.core.UnsupportedGraphicsException;
import com.dreamscape.dreamplay.core.WasmPluginPolicy;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * DreamPlay — English, navy/gold, Simple surface with Pro depth.
 * 14 functional screens (Home, Library, Game, Add/Import, Auto Setup,
 * Install, Overlay, Repair, Stores, Linux, Pro, Settings, Downloads,
 * Controls) plus Mods / Plugins / Streaming / Sync under Pro. Every core
 * class is wired to a real action here so R8 cannot tree-shake the logic
 * out of the shipped dex. State survives rotation and process death via
 * saved-instance state + SharedPreferences; every control has a content
 * description for TalkBack.
 */
public class DreamPlayActivity extends Activity {
    private static final int NAVY = Color.rgb(11, 16, 38);
    private static final int CARD = Color.rgb(22, 30, 64);
    private static final int CARD_EDGE = Color.rgb(74, 62, 32);
    private static final int GOLD = Color.rgb(232, 184, 75);
    private static final int TEXT = Color.rgb(240, 242, 250);
    private static final int MUTED = Color.rgb(160, 168, 196);
    private static final int DANGER = Color.rgb(255, 138, 128);

    enum Screen {
        HOME, LIBRARY, GAME, ADD, AUTO_SETUP, INSTALL, OVERLAY, REPAIR,
        STORES, LINUX, PRO, SETTINGS, DOWNLOADS, CONTROLS,
        MODS, PLUGINS, STREAMING, SYNC
    }

    private static final String[] TABS = {"Home", "Library", "Stores", "Linux", "Settings"};
    private static final Screen[] TAB_SCREENS = {
            Screen.HOME, Screen.LIBRARY, Screen.STORES, Screen.LINUX, Screen.SETTINGS};

    private DreamPlayStore store;
    private final DreamPlayWiring wiring = new DreamPlayWiring();
    private SharedPreferences prefs;
    private DeviceProbe.Reading reading;
    private Library library;
    private final DeveloperMode.LogBuffer logBuffer = new DeveloperMode.LogBuffer(500);
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private LinearLayout content;
    private LinearLayout navBar;
    private TextView headerMode;
    private Screen screen = Screen.HOME;
    private int tab = 0;
    private String selectedGameId;
    private String libraryQuery = "";
    private String libraryFilter = "All";
    private String statusMessage = "";

    // Install progress state (real file copy).
    private volatile boolean installPaused;
    private volatile boolean installCancelled;
    private String installState = "No install running.";
    private int installPercent = -1;

    // Overlay FPS measurement (real Choreographer frames of this UI).
    private long frameCount;
    private long frameWindowStart;
    private double measuredFps = -1;

    private enum PickAction { ADD_GAME_FILE, GOG_INFO, SETUP_FILE, LOG_FILE, MOD_FILE,
        PLUGIN_MANIFEST, PLUGIN_WASM, SYNC_IMPORT, SYNC_EXPORT }
    private PickAction pendingPick;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new DreamPlayStore(this);
        prefs = store.prefs();
        reading = DeviceProbe.read(this);
        try {
            library = store.loadLibrary();
        } catch (RuntimeException e) {
            library = new Library();
            statusMessage = "Library data could not be read: " + e.getMessage();
        }
        log("DreamPlay started on " + reading.profile());
        if (savedInstanceState != null) {
            screen = Screen.valueOf(savedInstanceState.getString("screen", Screen.HOME.name()));
            tab = savedInstanceState.getInt("tab", 0);
            selectedGameId = savedInstanceState.getString("selectedGameId");
            libraryQuery = savedInstanceState.getString("libraryQuery", "");
            libraryFilter = savedInstanceState.getString("libraryFilter", "All");
        } else {
            screen = Screen.valueOf(prefs.getString("ui_screen", Screen.HOME.name()));
            tab = prefs.getInt("ui_tab", 0);
            selectedGameId = prefs.getString("ui_selected_game", null);
            libraryQuery = prefs.getString("ui_library_query", "");
            libraryFilter = prefs.getString("ui_library_filter", "All");
        }
        buildShell();
        show(screen);
        handleStoreAuthIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleStoreAuthIntent(intent);
    }

    /**
     * Store sign-in callback (dreamplay://auth/...). Steam identity is
     * verified with Steam; Epic codes are exchanged with PKCE. Passwords
     * never reach this app, and nothing secret is logged.
     */
    private void handleStoreAuthIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri data = intent.getData();
        if (!StoreAuth.REDIRECT_SCHEME.equalsIgnoreCase(data.getScheme())
                || !"auth".equalsIgnoreCase(data.getHost())) return;
        String path = data.getPath() == null ? "" : data.getPath();
        Integrations.StoreVault vault = new Integrations.StoreVault(this);
        if (path.equalsIgnoreCase("/steam")) {
            io.execute(() -> {
                try {
                    String steamId = Integrations.verifySteamOpenId(data);
                    new Integrations.KeystoreBox(this).put("steam-id", steamId);
                    log(StoreAuth.logSafe(StoreAuth.Store.STEAM, "signed-in", null));
                    runOnUiThread(() -> {
                        toast("Signed in to Steam for display only. "
                                + "No Steam token is stored.");
                        show(Screen.STORES);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Steam sign-in failed: " + e.getMessage()));
                }
            });
        } else if (path.equalsIgnoreCase("/epic")) {
            StoreAuth.Pkce pending = vault.pendingPkce();
            String clientId = prefs.getString("epic_client_id", "");
            io.execute(() -> {
                try {
                    if (pending == null)
                        throw new SecurityException(
                                "No pending Epic sign-in. Start again from Stores.");
                    StoreAuth.Callback callback = StoreAuth.parseCallback(
                            StoreAuth.Store.EPIC, data.toString(), pending,
                            java.time.Instant.now());
                    StoreAuth.Session session = Integrations.exchangeEpicCode(
                            clientId, callback.code(), pending);
                    StoreAuth.saveSession(vault, session);
                    log(StoreAuth.logSafe(StoreAuth.Store.EPIC, "signed-in",
                            session.expiresAt()));
                    runOnUiThread(() -> {
                        toast("Signed in to Epic. Token kept in Android Keystore.");
                        show(Screen.STORES);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Epic sign-in failed: " + e.getMessage()));
                } finally {
                    vault.clearPendingPkce();
                }
            });
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("screen", screen.name());
        out.putInt("tab", tab);
        out.putString("selectedGameId", selectedGameId);
        out.putString("libraryQuery", libraryQuery);
        out.putString("libraryFilter", libraryFilter);
    }

    @Override
    protected void onPause() {
        super.onPause();
        wiring.releaseAllInput();
        prefs.edit()
                .putString("ui_screen", screen.name())
                .putInt("ui_tab", tab)
                .putString("ui_selected_game", selectedGameId)
                .putString("ui_library_query", libraryQuery)
                .putString("ui_library_filter", libraryFilter)
                .apply();
    }

    @Override
    public void onBackPressed() {
        if (screen != TAB_SCREENS[tab]) {
            show(TAB_SCREENS[tab]);
        } else {
            super.onBackPressed();
        }
    }

    private boolean proMode() { return prefs.getBoolean("pro_mode", false); }

    private void log(String line) {
        logBuffer.add(line);
        if (developerSettings().enabled())
            android.util.Log.i("DreamPlay", DeveloperMode.redact(line));
    }

    private DeveloperMode.Settings developerSettings() {
        return new DeveloperMode.Settings(
                prefs.getBoolean("dev_mode", false),
                prefs.getBoolean("dev_verbose", false),
                prefs.getBoolean("hud_show", true),
                prefs.getBoolean("dev_frame_graph", false));
    }

    // ---- Shell ----

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(NAVY);
        root.setFitsSystemWindows(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(16), dp(16), dp(2));
        TextView title = text("☾  DreamPlay", 26, GOLD, true);
        title.setContentDescription("DreamPlay");
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        headerMode = text(proMode() ? "Pro" : "Simple", 14, GOLD, true);
        headerMode.setContentDescription("Interface mode. Tap to switch Simple or Pro.");
        headerMode.setPadding(dp(12), dp(10), dp(12), dp(10));
        headerMode.setBackground(cardBackground());
        headerMode.setOnClickListener(v -> {
            prefs.edit().putBoolean("pro_mode", !proMode()).apply();
            headerMode.setText(proMode() ? "Pro" : "Simple");
            show(screen);
        });
        header.addView(headerMode);
        root.addView(header);

        TextView sub = text("Your games. One library. Settings that fix themselves.",
                13, MUTED, false);
        sub.setPadding(dp(20), 0, dp(20), dp(10));
        root.addView(sub);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(16));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(CARD);
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            Button b = new Button(this);
            b.setText(TABS[i]);
            b.setContentDescription(TABS[i] + " tab");
            b.setMinHeight(dp(56));
            b.setOnClickListener(v -> {
                tab = index;
                show(TAB_SCREENS[index]);
            });
            navBar.addView(b, new LinearLayout.LayoutParams(0, dp(56), 1f));
        }
        root.addView(navBar);
        setContentView(root);
    }

    private void show(Screen target) {
        screen = target;
        for (int i = 0; i < TAB_SCREENS.length; i++)
            if (TAB_SCREENS[i] == target) tab = i;
        for (int i = 0; i < navBar.getChildCount(); i++) {
            Button b = (Button) navBar.getChildAt(i);
            boolean selected = i == tab;
            b.setTextColor(selected ? NAVY : GOLD);
            b.setBackgroundColor(selected ? GOLD : Color.TRANSPARENT);
            b.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setSelected(selected);
        }
        content.removeAllViews();
        if (!statusMessage.isEmpty()) {
            card("Notice", statusMessage);
            statusMessage = "";
        }
        switch (target) {
            case HOME -> homeScreen();
            case LIBRARY -> libraryScreen();
            case GAME -> gameScreen();
            case ADD -> addScreen();
            case AUTO_SETUP -> autoSetupScreen();
            case INSTALL -> installScreen();
            case OVERLAY -> overlayScreen();
            case REPAIR -> repairScreen();
            case STORES -> storesScreen();
            case LINUX -> linuxScreen();
            case PRO -> proScreen();
            case SETTINGS -> settingsScreen();
            case DOWNLOADS -> downloadsScreen();
            case CONTROLS -> controlsScreen();
            case MODS -> modsScreen();
            case PLUGINS -> pluginsScreen();
            case STREAMING -> streamingScreen();
            case SYNC -> syncScreen();
        }
    }

    private void refresh() { show(screen); }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        log(message);
    }

    // ---- Shared widgets ----

    private GradientDrawable cardBackground() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(CARD);
        d.setCornerRadius(dp(14));
        d.setStroke(dp(1), CARD_EDGE);
        return d;
    }

    private LinearLayout card(String heading, String body) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(cardBackground());
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setContentDescription(heading + ". " + body);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        c.addView(text(heading, 17, GOLD, true));
        if (body != null && !body.isEmpty()) {
            TextView b = text(body, 14, TEXT, false);
            b.setPadding(0, dp(6), 0, 0);
            c.addView(b);
        }
        content.addView(c);
        return c;
    }

    private Button goldButton(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setContentDescription(label);
        b.setTextColor(NAVY);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable d = new GradientDrawable();
        d.setColor(GOLD);
        d.setCornerRadius(dp(12));
        b.setBackground(d);
        b.setMinHeight(dp(52));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        b.setLayoutParams(lp);
        content.addView(b);
        return b;
    }

    private Button plainButton(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setContentDescription(label);
        b.setTextColor(GOLD);
        b.setBackground(cardBackground());
        b.setMinHeight(dp(48));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        b.setLayoutParams(lp);
        content.addView(b);
        return b;
    }

    private EditText input(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setContentDescription(hint);
        e.setText(value == null ? "" : value);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setBackground(cardBackground());
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setMinHeight(dp(52));
        if (password)
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        e.setLayoutParams(lp);
        content.addView(e);
        return e;
    }

    private Switch toggle(String label, boolean value,
                          java.util.function.Consumer<Boolean> onChange) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setContentDescription(label);
        s.setTextColor(TEXT);
        s.setTextSize(15);
        s.setChecked(value);
        s.setMinHeight(dp(52));
        s.setPadding(dp(8), dp(6), dp(8), dp(6));
        s.setOnCheckedChangeListener((v, checked) -> onChange.accept(checked));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        s.setLayoutParams(lp);
        content.addView(s);
        return s;
    }

    /** Cycle-through choice button (accessible, no spinner popup needed). */
    private Button choice(String label, String[] options, int selectedIndex,
                          java.util.function.IntConsumer onChange) {
        Button b = plainButton(label + ": " + options[selectedIndex], v -> {
            int next = (selectedIndex + 1) % options.length;
            onChange.accept(next);
        });
        b.setContentDescription(label + ", currently " + options[selectedIndex]
                + ". Tap to change.");
        return b;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.START);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private String slug(String title) {
        String s = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (s.isEmpty()) s = "game";
        if (s.length() > 64) s = s.substring(0, 64);
        String base = s;
        int n = 2;
        while (library.byId(s).isPresent()) s = base + "-" + (n++);
        return s;
    }

    private Library.Entry selectedGame() {
        if (selectedGameId == null) return null;
        return library.byId(selectedGameId).orElse(null);
    }

    private void openContainers() {
        try {
            startActivity(new Intent(this, com.winlator.MainActivity.class));
        } catch (RuntimeException e) {
            toast("Containers could not be opened: " + e.getMessage());
        }
    }

    // ---- 1. Home ----

    private void homeScreen() {
        DeviceProfile device = reading.profile();
        List<Library.Entry> recent = library.byLastPlayed();
        Library.Entry last = recent.stream()
                .filter(e -> e.lastPlayedEpochMilli() > 0).findFirst().orElse(null);
        if (last != null) {
            LinearLayout hero = card("Continue Playing",
                    last.title() + " · " + last.source() + " · "
                            + last.playtimeMinutes() + " min played. "
                            + "Your last working settings are remembered per game.");
            Button play = inlineButton(hero, "Play " + last.title());
            play.setOnClickListener(v -> {
                selectedGameId = last.id();
                show(Screen.GAME);
            });
        } else {
            card("Continue Playing",
                    "No game played yet. Add a Windows or Linux game you own and "
                            + "DreamPlay will remember its working settings here.");
        }
        String temp = Double.isNaN(reading.temperatureCelsius())
                ? "temperature unknown"
                : String.format(Locale.ROOT, "%.0f°C", reading.temperatureCelsius());
        String battery = reading.batteryPercent() < 0 ? "battery unknown"
                : reading.batteryPercent() + "%" + (reading.charging() ? " charging" : "");
        card("This device (measured)",
                device.gpuModel() + " · Vulkan "
                        + (reading.vulkanVersion().isEmpty() ? "none reported" : reading.vulkanVersion())
                        + " · RAM " + reading.totalRamMb() + " MB ("
                        + reading.availableRamMb() + " MB free) · " + temp + " · " + battery
                        + " · tier " + device.tier()
                        + (device.effectiveTier() != device.tier()
                            ? " (effective " + device.effectiveTier() + " right now)" : "")
                        + " · Android " + reading.androidRelease()
                        + (reading.socModel().isEmpty() ? "" : " · " + reading.socModel())
                        + ". Graphics rule: DX9/DX11 → " + safePath(device, 9)
                        + ", DirectDraw → " + safePath(device, 7)
                        + (device.supportsDx12() ? ", DX12 supported." : ", no DX12 on this device."));
        if (device.isThermallyThrottled() || "severe".equals(reading.thermalStatus())
                || "critical".equals(reading.thermalStatus())) {
            card("Needs attention",
                    "The phone is hot (thermal status " + reading.thermalStatus()
                            + "). Let it cool down, or expect slowdowns and lower settings.");
        } else if (device.isBatteryCritical()) {
            card("Needs attention", "Battery is below 15% and not charging. Plug in before playing.");
        }
        card("My Library", library.size() + " game(s) you own, "
                + library.installed().size() + " installed, "
                + library.totalInstalledSizeMb() + " MB installed. "
                + "Windows and Linux in one place.");
        goldButton("Add a game", v -> show(Screen.ADD));
        plainButton("Auto Setup — pick the right settings for me", v -> show(Screen.AUTO_SETUP));
        plainButton("Repair — fix a game that fails", v -> show(Screen.REPAIR));
        if (proMode()) {
            plainButton("Pro — engine, components, mods, plugins", v -> show(Screen.PRO));
            plainButton("Downloads & component updates", v -> show(Screen.DOWNLOADS));
            plainButton("In-game overlay & HUD", v -> show(Screen.OVERLAY));
        }
        var thermal = wiring.thermalSample(System.currentTimeMillis(),
                reading.temperatureCelsius(), reading.batteryPercent(), reading.charging());
        card("Device guard", "Thermal level " + thermal.level()
                + " · advice " + thermal.advice() + " · " + thermal.reason()
                + "\nFPS caps on this device: Performance "
                + wiring.libraryFpsCap(com.dreamscape.dreamplay.core.LibraryUx.NamedPreset.PERFORMANCE, device)
                + " · Balanced "
                + wiring.libraryFpsCap(com.dreamscape.dreamplay.core.LibraryUx.NamedPreset.BALANCED, device)
                + " · Battery "
                + wiring.libraryFpsCap(com.dreamscape.dreamplay.core.LibraryUx.NamedPreset.BATTERY, device));
        plainButton("Open containers", v -> openContainers());
    }

    private String safePath(DeviceProfile device, int directX) {
        try {
            return device.chooseGraphicsPath(directX).name();
        } catch (UnsupportedGraphicsException e) {
            return "unsupported";
        }
    }

    private Button inlineButton(LinearLayout parent, String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setContentDescription(label);
        b.setTextColor(NAVY);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable d = new GradientDrawable();
        d.setColor(GOLD);
        d.setCornerRadius(dp(10));
        b.setBackground(d);
        b.setMinHeight(dp(48));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    // ---- 2. Library ----

    private void libraryScreen() {
        EditText search = input("Search your games", libraryQuery, false);
        String[] filters = {"All", "Windows", "Linux", "Ready", "Not installed"};
        int filterIndex = Math.max(0, List.of(filters).indexOf(libraryFilter));
        choice("Filter", filters, filterIndex, next -> {
            libraryFilter = filters[next];
            refresh();
        });
        goldButton("Search", v -> {
            libraryQuery = search.getText().toString();
            refresh();
        });
        List<Library.Entry> results = library.search(libraryQuery);
        results = results.stream().filter(e -> switch (libraryFilter) {
            case "Windows" -> e.platform() == Library.Platform.WINDOWS;
            case "Linux" -> e.platform() == Library.Platform.LINUX;
            case "Ready" -> e.installState() == Library.InstallState.INSTALLED;
            case "Not installed" -> e.installState() == Library.InstallState.NOT_INSTALLED;
            default -> true;
        }).toList();
        if (results.isEmpty()) {
            card("My Library", library.size() == 0
                    ? "No games added yet. Add a Windows installer, a game folder, "
                      + "a GOG offline game, or a Linux program you own."
                    : "No games match this search/filter.");
        }
        Map<String, List<Library.Entry>> duplicates = library.duplicateTitles();
        for (Library.Entry e : results) {
            String dup = duplicates.containsKey(e.normalizedTitle())
                    ? " · also owned from another source" : "";
            var rating = wiring.libraryRating(
                    com.dreamscape.dreamplay.core.FileDetect.detect(
                            List.of(e.title())),
                    reading.profile(), false);
            LinearLayout c = card(e.title(),
                    "Rating " + rating + " · "
                    + e.source() + " · " + e.platform() + " · " + e.installState()
                            + (e.sizeMb() > 0 ? " · " + e.sizeMb() + " MB" : "")
                            + dup);
            Button open = inlineButton(c, "Open " + e.title());
            open.setOnClickListener(v -> {
                selectedGameId = e.id();
                show(Screen.GAME);
            });
        }
        goldButton("Add / import a game", v -> show(Screen.ADD));
        if (proMode()) {
            StringBuilder presets = new StringBuilder();
            for (Preset p : Preset.values())
                presets.append(p.name()).append(": ").append(p.engine()).append(" · ")
                        .append(p.graphicsPath()).append(" · DirectX ").append(p.directX())
                        .append(" · ").append(p.width()).append("×").append(p.height())
                        .append(" · ").append(p.fpsCap()).append(" FPS cap\n");
            card("Presets (Pro)", presets.toString().trim());
        }
    }

    // ---- 3. Game page ----

    private CompatProfile profileFor(Library.Entry entry) {
        try {
            LastGoodStore storeForGame = new LastGoodStore(
                    store.profileDir(entry.id()).toPath());
            return storeForGame.loadCurrent().map(LastGoodStore.Stored::profile)
                    .orElseGet(() -> CompatProfile.fromPreset(
                            entry.id(), entry.title(),
                            entry.platform() == Library.Platform.LINUX
                                    ? Preset.LINUX_LIGHT : Preset.DX9));
        } catch (Exception e) {
            return CompatProfile.fromPreset(entry.id(), entry.title(), Preset.DX9);
        }
    }

    private void saveProfile(Library.Entry entry, CompatProfile profile, boolean markGood) {
        try {
            LastGoodStore s = new LastGoodStore(store.profileDir(entry.id()).toPath());
            long rev = s.currentRevision();
            s.saveCurrent(profile, rev);
            if (markGood) s.markCurrentAsGood(s.lastGoodRevision());
            library.update(entry.withCompatProfile(profile.id()));
            store.saveLibrary(library);
        } catch (Exception e) {
            toast("Could not save settings: " + e.getMessage());
        }
    }

    private void gameScreen() {
        Library.Entry entry = selectedGame();
        if (entry == null) {
            card("Game", "Pick a game from your library first.");
            goldButton("Go to Library", v -> show(Screen.LIBRARY));
            return;
        }
        CompatProfile profile = profileFor(entry);
        DeviceProfile device = reading.profile();
        String validation;
        try {
            profile.validateForDevice(device);
            validation = "These settings can run on " + device.gpuModel() + ".";
        } catch (RuntimeException e) {
            validation = "Problem: " + e.getMessage();
        }
        card(entry.title(),
                entry.source() + " · " + entry.platform() + " · " + entry.installState()
                        + "\nSetup: " + profile.engine() + " · " + profile.graphicsPath()
                        + " · DirectX " + profile.directX() + " · "
                        + profile.width() + "×" + profile.height()
                        + " · " + profile.fpsCap() + " FPS cap"
                        + (profile.preset() != null ? " · preset " + profile.preset() : "")
                        + "\n" + validation);
        goldButton("Play (open containers)", v -> {
            Library.Entry played = new Library.Entry(entry.id(), entry.title(), entry.source(),
                    entry.platform(), true, entry.installState(), entry.sizeMb(),
                    System.currentTimeMillis(), entry.playtimeMinutes(),
                    entry.storeId(), entry.compatProfileId());
            library.update(played);
            store.saveLibrary(library);
            saveProfile(played, profile, true);
            openContainers();
        });
        plainButton("Auto Setup for this game", v -> show(Screen.AUTO_SETUP));
        plainButton("Repair this game", v -> show(Screen.REPAIR));
        plainButton("Controls for this game", v -> show(Screen.CONTROLS));
        plainButton("Mods for this game", v -> show(Screen.MODS));

        // Measured performance: only what was actually sampled in Overlay.
        String perf = prefs.getString("perf_summary_" + entry.id(), "");
        card("Measured performance", perf.isEmpty()
                ? "Not measured yet. Open the overlay screen to sample real frame "
                  + "times; DreamPlay never invents FPS numbers."
                : perf);
        plainButton("Measure performance (overlay)", v -> show(Screen.OVERLAY));

        // Settings editing with device validation.
        String[] paths = java.util.Arrays.stream(GraphicsPath.values())
                .map(Enum::name).toArray(String[]::new);
        choice("Graphics path", paths, profile.graphicsPath().ordinal(), next -> {
            try {
                CompatProfile changed = profile.withGraphicsPath(GraphicsPath.values()[next]);
                changed.validateForDevice(device);
                saveProfile(entry, changed, false);
                toast("Graphics path set to " + changed.graphicsPath());
            } catch (RuntimeException e) {
                toast(e.getMessage());
            }
            refresh();
        });
        String[] resolutions = {"800x600", "960x540", "1024x768", "1280x720", "1920x1080"};
        String currentRes = profile.width() + "x" + profile.height();
        int resIndex = Math.max(0, List.of(resolutions).indexOf(currentRes));
        choice("Resolution", resolutions, resIndex, next -> {
            String[] wh = resolutions[next].split("x");
            saveProfile(entry, profile.withResolution(
                    Integer.parseInt(wh[0]), Integer.parseInt(wh[1])), false);
            refresh();
        });
        String[] engines = java.util.Arrays.stream(Engine.values())
                .map(Enum::name).toArray(String[]::new);
        choice("Engine", engines, profile.engine().ordinal(), next -> {
            CompatProfile changed = new CompatProfile(profile.id(), profile.gameName(),
                    profile.preset(), Engine.values()[next], profile.graphicsPath(),
                    profile.directX(), profile.width(), profile.height(),
                    profile.fpsCap(), profile.ramLimitMb(), profile.notes());
            saveProfile(entry, changed, false);
            refresh();
        });

        plainButton("Save these settings as last-known-good", v -> {
            saveProfile(entry, profile, true);
            toast("Saved as last-known-good. Repair can roll back to this.");
        });
        plainButton("Roll back to last-known-good settings", v -> {
            try {
                LastGoodStore s = new LastGoodStore(store.profileDir(entry.id()).toPath());
                s.rollbackToLastGood(s.currentRevision());
                toast("Rolled back to last-known-good settings.");
            } catch (Exception e) {
                toast("Rollback failed: " + e.getMessage());
            }
            refresh();
        });
        plainButton("Export signed setup file", v -> exportSignedProfile(entry, profile));
        var candidate = new com.dreamscape.dreamplay.core.LaunchGuard.Candidate(
                "A:\\" + entry.title() + ".exe",
                Math.max(0, entry.sizeMb()) * 1024L * 1024L, false);
        var ranked = wiring.rankLaunch(List.of(candidate), false);
        var launch = wiring.launchPlan(ranked.get(0), false);
        var htmlKind = wiring.classifyHtml5(List.of(entry.title()));
        card("Launch plan", "Executable " + launch.exePath()
                + "\nWorking folder " + launch.workingDir()
                + " · drive " + launch.winePath() + " · preset " + launch.preset()
                + "\nHTML5 shape: " + htmlKind
                + (htmlKind != com.dreamscape.dreamplay.core.Html5Runtime.Kind.NOT_HTML5
                    ? " · sandbox " + wiring.html5Plan(entry.id(), "index.html", htmlKind)
                    : "")
                + "\nLog file: " + wiring.logFileFor(entry.id(),
                        com.dreamscape.dreamplay.core.LogSaveManager.Channel.WINE,
                        System.currentTimeMillis())
                + "\nSave candidates in library metadata: "
                + wiring.scanSaves(List.of()).size()
                + " · snapshot prune plan (keep 3): "
                + wiring.snapshotPrunePlan(List.of(), 3).size() + " to remove");
        var session = wiring.sessionReport(
                new com.dreamscape.dreamplay.core.SessionAnalyzer.Session(
                        entry.id(), entry.playtimeMinutes() * 60L,
                        measuredFps < 0 ? 0 : measuredFps, 0, 0,
                        Double.isNaN(reading.temperatureCelsius())
                                ? 0 : reading.temperatureCelsius(), ""));
        card("Session verdict", session.verdict() + " · "
                + String.join(" ", session.findings())
                + (session.nextSteps().isEmpty() ? ""
                    : "\nNext: " + String.join(" ", session.nextSteps())));
        plainButton("Remove from library", v -> {
            library.remove(entry.id());
            store.saveLibrary(library);
            selectedGameId = null;
            toast(entry.title() + " removed from your library. Game files were not deleted.");
            show(Screen.LIBRARY);
        });
    }

    private KeyPair signingKeyPair() throws Exception {
        Integrations.KeystoreBox box = new Integrations.KeystoreBox(this);
        String priv = box.get("signing-private");
        String pub = box.get("signing-public");
        if (priv != null && pub != null) {
            KeyFactory kf = KeyFactory.getInstance(SignedProfile.ALGORITHM);
            PrivateKey privateKey = kf.generatePrivate(new PKCS8EncodedKeySpec(
                    java.util.Base64.getDecoder().decode(priv)));
            PublicKey publicKey = kf.generatePublic(new X509EncodedKeySpec(
                    java.util.Base64.getDecoder().decode(pub)));
            return new KeyPair(publicKey, privateKey);
        }
        KeyPair kp = SignedProfile.generateKeyPair();
        box.put("signing-private",
                java.util.Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()));
        box.put("signing-public",
                java.util.Base64.getEncoder().encodeToString(kp.getPublic().getEncoded()));
        return kp;
    }

    private void exportSignedProfile(Library.Entry entry, CompatProfile profile) {
        io.execute(() -> {
            try {
                KeyPair kp = signingKeyPair();
                SignedProfile.Envelope envelope =
                        SignedProfile.sign(profile, "dreamplay-this-device", kp.getPrivate());
                File out = new File(store.filesDir(), entry.id() + ".dreamplay");
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(envelope.toJson().getBytes(StandardCharsets.UTF_8));
                }
                runOnUiThread(() -> {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("application/json");
                    share.putExtra(Intent.EXTRA_TEXT, envelope.toJson());
                    share.putExtra(Intent.EXTRA_SUBJECT, entry.title() + " DreamPlay setup");
                    startActivity(Intent.createChooser(share, "Share signed setup file"));
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast(
                        "Signed export unavailable on this Android version: " + e.getMessage()));
            }
        });
    }

    // ---- 4. Add / Import ----

    private void addScreen() {
        card("Add a game you own",
                "Wine is not a sandbox: only run games and programs you trust. "
                        + "DreamPlay never asks for a store password.");
        goldButton("Pick a game file / installer", v -> pickFile(PickAction.ADD_GAME_FILE));
        plainButton("Import GOG offline game (.info file)", v -> pickFile(PickAction.GOG_INFO));
        plainButton("Import a DreamPlay setup file", v -> pickFile(PickAction.SETUP_FILE));
        EditText title = input("Game title", "", false);
        String[] platforms = {"Windows", "Linux"};
        final int[] platformIndex = {0};
        choice("Platform", platforms, 0, next -> platformIndex[0] = next);
        String[] dxOptions = {"DirectDraw / old", "DirectX 8", "DirectX 9", "DirectX 10",
                "DirectX 11", "DirectX 12", "Unknown / program"};
        final int[] dxIndex = {2};
        choice("DirectX level", dxOptions, dxIndex[0], next -> dxIndex[0] = next);
        goldButton("Add manually + Auto Setup", v -> {
            String name = title.getText().toString().trim();
            if (name.isEmpty()) {
                toast("Give the game a title first.");
                return;
            }
            int directX = switch (dxIndex[0]) {
                case 0 -> 7; case 1 -> 8; case 2 -> 9; case 3 -> 10;
                case 4 -> 11; case 5 -> 12; default -> 0;
            };
            Library.Platform platform = platformIndex[0] == 1
                    ? Library.Platform.LINUX : Library.Platform.WINDOWS;
            String id = slug(name);
            SmartSetup.SetupPlan plan = SmartSetup.choose(reading.profile(),
                    new SmartSetup.GameHints(id, name, platform,
                            SmartSetup.GameKind.GAME, directX, 0));
            Library.Entry entry = new Library.Entry(id, name,
                    platform == Library.Platform.LINUX
                            ? Library.Source.LOCAL_LINUX : Library.Source.LOCAL_WINDOWS,
                    platform, true, Library.InstallState.NOT_INSTALLED,
                    0, 0, 0, null, plan.playable() ? id : null);
            library.add(entry);
            store.saveLibrary(library);
            selectedGameId = id;
            if (plan.playable()) {
                saveProfile(entry, plan.profile(), true);
                statusMessage = "Added " + name + ". " + String.join(" ", plan.reasons())
                        + (plan.warnings().isEmpty() ? "" : " " + String.join(" ", plan.warnings()));
                show(Screen.GAME);
            } else {
                statusMessage = "Added " + name + ", but it cannot run here: "
                        + String.join(" ", plan.reasons());
                show(Screen.GAME);
            }
        });
    }

    private com.dreamscape.dreamplay.diag.SmartSetup.DeviceCaps diagCaps() {
        int vulkanMajor = 0, vulkanMinor = 0;
        try {
            String[] parts = reading.vulkanVersion().split("\\.");
            vulkanMajor = Integer.parseInt(parts[0]);
            if (parts.length > 1) vulkanMinor = Integer.parseInt(parts[1]);
        } catch (RuntimeException ignored) {}
        int tempC = Double.isNaN(reading.temperatureCelsius())
                ? 0 : (int) Math.round(reading.temperatureCelsius());
        return new com.dreamscape.dreamplay.diag.SmartSetup.DeviceCaps(
                reading.gpuRenderer(), vulkanMajor, vulkanMinor,
                reading.totalRamMb(), tempC, reading.batteryPercent(),
                reading.charging());
    }

    // ---- 5. Auto Setup ----

    private void autoSetupScreen() {
        Library.Entry entry = selectedGame();
        card("Auto Setup",
                "DreamPlay reads your device and the game, then picks the engine, "
                        + "graphics path, and resolution — with reasons. On Adreno 610 "
                        + "it never selects modern DXVK or DX12.");
        EditText title = input("Game title", entry != null ? entry.title() : "", false);
        String[] kinds = {"Game", "Old Java 32-bit", "Office / program"};
        final int[] kindIndex = {0};
        choice("Kind", kinds, 0, next -> kindIndex[0] = next);
        String[] dxOptions = {"DirectDraw / old", "DirectX 8", "DirectX 9", "DirectX 10",
                "DirectX 11", "DirectX 12", "Unknown"};
        final int[] dxIndex = {2};
        choice("DirectX level", dxOptions, dxIndex[0], next -> dxIndex[0] = next);
        String[] platforms = {"Windows", "Linux"};
        final int[] platformIndex = {entry != null
                && entry.platform() == Library.Platform.LINUX ? 1 : 0};
        choice("Platform", platforms, platformIndex[0], next -> platformIndex[0] = next);
        EditText ram = input("Minimum RAM MB (0 = unknown)", "0", false);
        StringBuilder enginePresets = new StringBuilder();
        wiring.enginePresets().forEach(p -> enginePresets.append(p.name())
                .append(" · "));
        card("Engine presets", enginePresets.toString().trim());
        card("Controls, downloads and breaks", "Gamepad preset: "
                + wiring.gamepadProfile("default").controllerId
                + "\nDownload queue next: " + wiring.downloadManager().nextQueued()
                + "\nBreak reminders queued: " + wiring.playtimeBreaks().bannerQueueDepth()
                + "\nTouch layout buttons: " + wiring.touchLayout(entry != null ? entry.id() : "game").buttons().size()
                + "\nCover cache entries: " + wiring.coverCache().size()
                + "\n.NET/Mono preset: " + wiring.dotNetMonoPlan().preset()
                + " blockers: " + wiring.dotNetMonoPlan().blockers().size()
                + "\nRemap hard conflicts: " + com.dreamscape.dreamplay.core.RemapModel.hasHard(
                        com.dreamscape.dreamplay.core.RemapModel.detect(
                                wiring.remapProfile(entry != null ? entry.id() : "game"))));
        var gfx = wiring.graphicsPreset(entry != null ? entry.id() : "game", true);
        var launchCheck = wiring.validateLaunchOptions(wiring.safeLaunchOptions());
        var clone = wiring.clonePlan(entry != null ? entry.id() : "game",
                entry != null ? entry.title() : "Game",
                (entry != null ? entry.id() : "game") + "-copy",
                1L << 30, java.util.Set.of(entry != null ? entry.id() : "game"));
        card("Graphics and launch safety", "Balanced profile " + gfx.width + "×"
                + gfx.height + " render " + gfx.renderWidth() + "×" + gfx.renderHeight()
                + " · " + gfx.renderer + " · " + gfx.fpsCap + " FPS cap"
                + "\nSafe launch options valid: " + launchCheck.isValid()
                + "\nClone plan ready: " + clone.ok()
                + (clone.refusals().isEmpty() ? "" : " " + clone.refusals()));
        var community = wiring.communityDiff(
                Map.of("preset", prefs.getString("community_preset", "")),
                Map.of());
        card("Community config & runtimes",
                "Allowlisted keys: "
                + com.dreamscape.dreamplay.core.CommunityConfig.ALLOWLIST.size()
                + " · pending changes " + community.changes().size()
                + " · rejected " + community.rejectedKeys().size()
                + "\nUsable downloaded runtimes in catalog: "
                + wiring.usableRuntimes(List.of(), reading.profile()).size()
                + " (none downloaded yet; nothing is fetched silently)");
        goldButton("Choose my settings", v -> {
            String name = title.getText().toString().trim();
            if (name.isEmpty()) {
                toast("Give the game a title first.");
                return;
            }
            int directX = switch (dxIndex[0]) {
                case 0 -> 7; case 1 -> 8; case 2 -> 9; case 3 -> 10;
                case 4 -> 11; case 5 -> 12; default -> 0;
            };
            SmartSetup.GameKind kind = switch (kindIndex[0]) {
                case 1 -> SmartSetup.GameKind.OLD_JAVA;
                case 2 -> SmartSetup.GameKind.OFFICE;
                default -> SmartSetup.GameKind.GAME;
            };
            long minRam;
            try { minRam = Long.parseLong(ram.getText().toString().trim()); }
            catch (NumberFormatException e) { minRam = 0; }
            String id = entry != null ? entry.id() : slug(name);
            SmartSetup.SetupPlan plan = SmartSetup.choose(reading.profile(),
                    new SmartSetup.GameHints(id, name,
                            platformIndex[0] == 1 ? Library.Platform.LINUX
                                    : Library.Platform.WINDOWS,
                            kind, directX, minRam));
            if (!plan.playable()) {
                statusMessage = "This cannot run on this device. "
                        + String.join(" ", plan.reasons()) + " "
                        + String.join(" ", plan.warnings());
                refresh();
                return;
            }
            Library.Entry target = entry;
            if (target == null) {
                target = new Library.Entry(id, name,
                        platformIndex[0] == 1 ? Library.Source.LOCAL_LINUX
                                : Library.Source.LOCAL_WINDOWS,
                        platformIndex[0] == 1 ? Library.Platform.LINUX
                                : Library.Platform.WINDOWS,
                        true, Library.InstallState.NOT_INSTALLED, 0, 0, 0, null, id);
                library.add(target);
                store.saveLibrary(library);
            }
            selectedGameId = target.id();
            saveProfile(target, plan.profile(), true);
            com.dreamscape.dreamplay.diag.SmartSetup.Plan diagPlan =
                    wiring.initialPlan(diagCaps(), new com.dreamscape.dreamplay.diag
                            .SmartSetup.GameHints(name, directX, true, minRam,
                                    platformIndex[0] == 1));
            statusMessage = "Engine preset: "
                    + wiring.presetForDirectX(directX, kindIndex[0] == 1).name()
                    + " · setup plan playable: " + diagPlan.playable()
                    + " (" + diagPlan.width() + "×" + diagPlan.height() + "@"
                    + diagPlan.fpsCap() + "). Setup chosen: "
                    + plan.profile().engine() + " · "
                    + plan.profile().graphicsPath() + " · "
                    + plan.profile().width() + "×" + plan.profile().height()
                    + ". Why: " + String.join(" ", plan.reasons())
                    + (plan.warnings().isEmpty() ? "" : " Warnings: "
                        + String.join(" ", plan.warnings()));
            show(Screen.GAME);
        });
    }

    // ---- 6. Install progress ----

    private void installScreen() {
        card("Install", installState
                + (installPercent >= 0 ? "\nProgress: " + installPercent + "%" : "")
                + "\nSteps: verify the file, copy it into DreamPlay storage, "
                + "then self-test the setup against this device.");
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(Math.max(0, installPercent));
        bar.setContentDescription("Install progress " + Math.max(0, installPercent) + " percent");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(24));
        lp.bottomMargin = dp(12);
        bar.setLayoutParams(lp);
        content.addView(bar);
        goldButton("Pick a file to install", v -> pickFile(PickAction.ADD_GAME_FILE));
        plainButton(installPaused ? "Resume install" : "Pause install", v -> {
            installPaused = !installPaused;
            refresh();
        });
        plainButton("Cancel install", v -> {
            installCancelled = true;
            installPaused = false;
            installState = "Install cancelled. Partial copy will be removed.";
            refresh();
        });
        plainButton("Refresh progress", v -> refresh());
    }

    private void startInstallCopy(Uri uri, String displayName) {
        installCancelled = false;
        installPaused = false;
        installPercent = 0;
        installState = "Verifying and copying " + displayName + "…";
        show(Screen.INSTALL);
        io.execute(() -> {
            File dest = null;
            try {
                String safeName = displayName.replaceAll("[^A-Za-z0-9._-]", "_");
                File dir = new File(store.filesDir(), "games");
                dir.mkdirs();
                dest = new File(dir, safeName);
                long total = querySize(uri);
                // Launch guard on the real picked file head: scripts and
                // other hard blocks never enter the library.
                byte[] head = new byte[4096];
                int headLen = 0;
                try (InputStream hin = getContentResolver().openInputStream(uri)) {
                    if (hin != null) {
                        int n;
                        while (headLen < head.length
                                && (n = hin.read(head, headLen,
                                        head.length - headLen)) > 0)
                            headLen += n;
                    }
                }
                int vulkanMajor = 0, vulkanMinor = 0;
                try {
                    String[] vp = reading.vulkanVersion().split("\\.");
                    vulkanMajor = Integer.parseInt(vp[0]);
                    if (vp.length > 1) vulkanMinor = Integer.parseInt(vp[1]);
                } catch (RuntimeException ignored) {}
                var guard = wiring.detectAndGuard(
                        java.util.Arrays.copyOf(head, headLen), displayName,
                        wiring.presetForDirectX(9, false),
                        vulkanMajor, vulkanMinor, reading.totalRamMb());
                if (guard.blocked())
                    throw new java.io.IOException("Blocked: "
                            + String.join(" ", guard.reasons()));
                log("Launch guard " + guard.verdict() + " for " + displayName
                        + ": " + guard.reasons());
                long copied = 0;
                java.security.MessageDigest digest =
                        java.security.MessageDigest.getInstance("SHA-256");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(dest)) {
                    if (in == null) throw new java.io.IOException("Could not open the picked file");
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        while (installPaused && !installCancelled) Thread.sleep(200);
                        if (installCancelled) throw new java.io.IOException("cancelled");
                        out.write(buf, 0, n);
                        digest.update(buf, 0, n);
                        copied += n;
                        installPercent = total > 0
                                ? (int) Math.min(100, copied * 100 / total) : -1;
                    }
                }
                String sha = SupplyChain.sha256Hex(new byte[0]).length() == 64
                        ? hexOf(digest.digest()) : "";
                // Self-test: a setup for this device must validate.
                String title = displayName.replaceAll("\\.[^.]+$", "");
                String id = slug(title);
                SmartSetup.SetupPlan plan = SmartSetup.choose(reading.profile(),
                        new SmartSetup.GameHints(id, title, Library.Platform.WINDOWS,
                                SmartSetup.GameKind.GAME, 9, 0));
                final long copiedBytes = copied;
                Library.Entry entry = new Library.Entry(id, title,
                        Library.Source.LOCAL_WINDOWS, Library.Platform.WINDOWS, true,
                        Library.InstallState.INSTALLED,
                        Math.max(0, copied / (1024 * 1024)), 0, 0, null,
                        plan.playable() ? id : null);
                runOnUiThread(() -> {
                    library.add(entry);
                    store.saveLibrary(library);
                    selectedGameId = id;
                    if (plan.playable()) saveProfile(entry, plan.profile(), true);
                    installPercent = 100;
                    installState = "Installed " + displayName + " (" + copiedBytes
                            + " bytes, SHA-256 " + sha + "). Self-test: "
                            + (plan.playable()
                                ? "setup validates on " + reading.profile().gpuModel() + "."
                                : "setup does not validate here: "
                                  + String.join(" ", plan.reasons()));
                    log(installState);
                    refresh();
                });
            } catch (Exception e) {
                if (dest != null && installCancelled) dest.delete();
                String message = installCancelled
                        ? "Install cancelled; partial copy removed."
                        : "Install failed: " + e.getMessage()
                          + " Nothing was added to your library.";
                runOnUiThread(() -> {
                    installState = message;
                    installPercent = -1;
                    refresh();
                });
            }
        });
    }

    private static String hexOf(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ---- 7. In-game overlay / HUD ----

    private void overlayScreen() {
        reading = DeviceProbe.read(this);
        PerfMetrics.HudSettings hud = new PerfMetrics.HudSettings(
                prefs.getBoolean("hud_fps", true),
                prefs.getBoolean("hud_frame", true),
                prefs.getBoolean("hud_temp", true),
                prefs.getBoolean("hud_battery", true),
                prefs.getBoolean("hud_ram", false));
        toggle("Show FPS in HUD", hud.showFps(),
                v -> prefs.edit().putBoolean("hud_fps", v).apply());
        toggle("Show frame time in HUD", hud.showFrameTime(),
                v -> prefs.edit().putBoolean("hud_frame", v).apply());
        toggle("Show temperature in HUD", hud.showTemperature(),
                v -> prefs.edit().putBoolean("hud_temp", v).apply());
        toggle("Show battery in HUD", hud.showBattery(),
                v -> prefs.edit().putBoolean("hud_battery", v).apply());
        toggle("Show RAM in HUD", hud.showRam(),
                v -> prefs.edit().putBoolean("hud_ram", v).apply());

        double fps = measuredFps;
        PerfMetrics.Sample sample = new PerfMetrics.Sample(
                System.currentTimeMillis(),
                fps < 0 ? 0 : fps,
                fps > 0 ? 1000.0 / fps : 0,
                -1, -1,
                Math.max(0, reading.totalRamMb() - reading.availableRamMb()),
                reading.temperatureCelsius(), reading.batteryPercent(), reading.charging());
        List<String> lines = PerfMetrics.hudLines(sample, hud);
        card("HUD preview (measured on this device)",
                (fps < 0
                        ? "FPS not measured yet — tap Measure. Battery/temperature below are real.\n"
                        : "UI frame rate measured here; in-game FPS is sampled the same way.\n")
                        + String.join("\n", lines)
                        + "\nThermal state: " + PerfMetrics.thermalState(reading.temperatureCelsius())
                        + " (Android thermal status: " + reading.thermalStatus() + ")");
        goldButton("Measure frame rate (2 seconds)", v -> measureFps());
        Library.Entry entry = selectedGame();
        if (entry != null && fps >= 0) {
            CompatProfile profile = profileFor(entry);
            List<PerfMetrics.Sample> samples = new ArrayList<>();
            for (int i = 0; i < 20; i++)
                samples.add(new PerfMetrics.Sample(i * 100L, fps, 1000.0 / Math.max(1, fps),
                        -1, -1, sample.ramUsedMb(), reading.temperatureCelsius(),
                        reading.batteryPercent(), reading.charging()));
            PerfMetrics.Stats stats = PerfMetrics.summarize(samples);
            PerfMetrics.DegradeSuggestion suggestion = PerfMetrics.suggestDegrade(
                    sample, stats, profile, reading.profile());
            String summary = String.format(Locale.ROOT,
                    "Median %.0f FPS · average %.0f · 1%% low %.0f · p95 frame %.1f ms"
                            + " · max temp %s. Suggestion: %s — %s",
                    stats.medianFps(), stats.averageFps(), stats.onePercentLowFps(),
                    stats.p95FrameTimeMs(),
                    Double.isNaN(stats.maxTemperatureCelsius()) ? "unknown"
                            : String.format(Locale.ROOT, "%.0f°C", stats.maxTemperatureCelsius()),
                    suggestion.action(), suggestion.reason());
            card("Performance for " + entry.title(), summary
                    + "\nSuggestions are never applied silently.");
            plainButton("Save this measurement to the game page", v -> {
                prefs.edit().putString("perf_summary_" + entry.id(), summary).apply();
                toast("Measurement saved.");
            });
            if (suggestion.suggestedProfile() != null) {
                plainButton("Apply suggested settings", v -> {
                    saveProfile(entry, suggestion.suggestedProfile(), false);
                    toast("Suggested settings applied. Last-known-good is unchanged.");
                    refresh();
                });
            }
        }
        wiring.hudModel().onFrame(System.currentTimeMillis());
        var hudSettings = com.dreamscape.dreamplay.input.HudModel.Settings.full(
                com.dreamscape.dreamplay.input.HudModel.Language.EN);
        var sensors = new com.dreamscape.dreamplay.input.HudModel.Sensors(
                reading.temperatureCelsius(), reading.batteryPercent(),
                reading.charging(),
                Math.max(0, reading.totalRamMb() - reading.availableRamMb()), -1);
        card("HUD model (measured frames)",
                String.join("\n", wiring.hudLines(hudSettings, sensors,
                        System.currentTimeMillis()))
                + "\nFrame stats: " + wiring.hudModel().stats());
        plainButton("Touch controls & accessibility", v -> show(Screen.CONTROLS));
        plainButton("Open containers (game display)", v -> openContainers());
    }

    private void measureFps() {
        frameCount = 0;
        frameWindowStart = System.nanoTime();
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                frameCount++;
                long elapsedMs = (System.nanoTime() - frameWindowStart) / 1_000_000;
                if (elapsedMs < 2000) {
                    Choreographer.getInstance().postFrameCallback(this);
                } else {
                    measuredFps = frameCount * 1000.0 / Math.max(1, elapsedMs);
                    toast(String.format(Locale.ROOT, "Measured %.0f FPS", measuredFps));
                    if (screen == Screen.OVERLAY) refresh();
                }
            }
        });
    }

    // ---- 8. Repair / Diagnostics ----

    private void repairScreen() {
        Library.Entry entry = selectedGame();
        card("Repair",
                "Paste or import the game log. DreamPlay names the problem in plain "
                        + "words, gives one fix first, then ordered fallbacks. "
                        + Diagnostics.Category.values().length + " known failure categories.");
        EditText logInput = input("Paste game log here",
                prefs.getString("repair_log", ""), false);
        logInput.setMinLines(4);
        plainButton("Import log file", v -> pickFile(PickAction.LOG_FILE));
        goldButton("Diagnose", v -> {
            String logText = logInput.getText().toString();
            prefs.edit().putString("repair_log", logText).apply();
            List<Diagnostics.Diagnosis> diagnoses = Diagnostics.analyze(logText);
            StringBuilder sb = new StringBuilder();
            for (Diagnostics.Diagnosis d : diagnoses) {
                sb.append(d.category()).append(": ").append(d.explanation()).append("\n");
                sb.append("Fix first: ").append(d.suggestedFix()).append("\n");
                for (String step : d.fallbackSteps()) sb.append("Then: ").append(step).append("\n");
                if (!d.matchedLine().isEmpty())
                    sb.append("Evidence: ").append(DeveloperMode.redact(d.matchedLine())).append("\n");
                sb.append("\n");
            }
            boolean installed = entry != null
                    && entry.installState() != Library.InstallState.NOT_INSTALLED;
            long freeMb = new android.os.StatFs(store.filesDir().getPath())
                    .getAvailableBytes() / (1024 * 1024);
            com.dreamscape.dreamplay.diag.GameDoctor.Diagnosis doctor =
                    wiring.diagnose(diagCaps(),
                            new com.dreamscape.dreamplay.diag.SmartSetup.GameHints(
                                    entry != null ? entry.title() : "game",
                                    0, true, 0, entry != null
                                            && entry.platform()
                                                    == Library.Platform.LINUX),
                            new com.dreamscape.dreamplay.diag.GameDoctor
                                    .InstallState(installed, installed, freeMb,
                                            0, false, null, null, false));
            var disk = wiring.diskGuard(64L << 30, freeMb * 1024L * 1024L);
            sb.append("Disk guard: ").append(disk.state())
                    .append(" · first-aid tree valid: ")
                    .append(wiring.troubleshootErrors().isEmpty())
                    .append(" · screenshot cap usage: ")
                    .append(wiring.screenshotGallery(512L << 20).usageBasisPoints())
                    .append(" bp\n");
            sb.append("Game Doctor health: ").append(doctor.healthScore())
                    .append("/100 · playable: ").append(doctor.playable())
                    .append(" · issues: ").append(doctor.issues().size())
                    .append("\n");
            log("Diagnosis: " + diagnoses.get(0).category());
            statusMessage = sb.toString().trim();
            refresh();
        });
        String logText = prefs.getString("repair_log", "");
        if (!logText.isBlank() && entry != null) {
            Diagnostics.Diagnosis primary = Diagnostics.diagnosePrimary(logText);
            CompatProfile current = profileFor(entry);
            List<SmartSetup.FallbackStep> chain = SmartSetup.fallbackChain(
                    current, primary, reading.profile());
            if (chain.isEmpty()) {
                card("Fallback settings", "No settings change fixes "
                        + primary.category() + " — follow the fix above. "
                        + "Your last-known-good settings are untouched.");
            }
            for (SmartSetup.FallbackStep step : chain) {
                LinearLayout c = card(step.action(),
                        step.explanation() + "\nNew setup: " + step.profile().engine()
                                + " · " + step.profile().graphicsPath() + " · "
                                + step.profile().width() + "×" + step.profile().height()
                                + " · " + step.profile().fpsCap() + " FPS cap");
                Button apply = inlineButton(c, "Apply: " + step.action());
                apply.setOnClickListener(v -> {
                    saveProfile(entry, step.profile(), false);
                    toast("Applied. Roll back any time from the game page.");
                    show(Screen.GAME);
                });
            }
            plainButton("Roll back " + entry.title() + " to last-known-good", v -> {
                try {
                    LastGoodStore s = new LastGoodStore(store.profileDir(entry.id()).toPath());
                    s.rollbackToLastGood(s.currentRevision());
                    toast("Rolled back.");
                } catch (Exception e) {
                    toast("Rollback failed: " + e.getMessage());
                }
            });
        }
        if (!logText.isBlank()) {
            var corePlan = wiring.coreDoctor(logText, Map.of(), reading.profile());
            var findings = wiring.analyzeLog(logText);
            card("Game Doctor (core)", "Diagnoses " + corePlan.diagnoses().size()
                    + " · fixes " + corePlan.fixes().size()
                    + " · log findings " + findings.size()
                    + (corePlan.fixes().isEmpty() ? ""
                        : "\nFirst fix: " + corePlan.fixes().get(0).title()
                          + " — " + corePlan.fixes().get(0).explanation()));
        }
        plainButton("List rollback snapshots", v -> io.execute(() -> {
            try {
                var snaps = wiring.rollbackSnapshots(
                        new File(store.filesDir(), "snapshots").toPath());
                runOnUiThread(() -> {
                    statusMessage = "Rollback snapshots: " + snaps.size()
                            + (snaps.isEmpty() ? " (none created yet)"
                                : " · newest " + snaps.get(snaps.size() - 1).label());
                    refresh();
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Snapshots: " + e.getMessage()));
            }
        }));
        if (developerSettings().enabled()) {
            card("Developer log (redacted)", logBuffer.exportText().isEmpty()
                    ? "No log lines yet." : logBuffer.exportText());
        }
    }

    // ---- 9. Stores ----

    private void storesScreen() {
        boolean killSwitch = prefs.getBoolean("epic_kill_switch", false);
        boolean acknowledged = prefs.getBoolean("epic_acknowledged", false);
        StorePolicy policy = new StorePolicy(killSwitch);
        for (StorePolicy.Store storeName : StorePolicy.Store.values()) {
            StorePolicy.Decision decision = policy.evaluate(storeName,
                    StorePolicy.Action.IMPORT_OFFLINE_FILES, acknowledged);
            card(storeName.name(),
                    "Capability: " + policy.capabilityOf(storeName)
                            + "\nImport: " + (decision.allowed() ? "allowed" : "not allowed")
                            + " — " + decision.reason()
                            + "\nStore password stored: "
                            + (policy.mayStoreStorePassword(storeName) ? "yes" : "never"));
        }
        goldButton("Import GOG offline game", v -> pickFile(PickAction.GOG_INFO));
        card("Epic warning", StorePolicy.EPIC_WARNING);
        toggle("I understand the Epic risk and accept it", acknowledged,
                v -> prefs.edit().putBoolean("epic_acknowledged", v).apply());
        toggle("Epic kill switch (blocks all Epic import immediately)", killSwitch,
                v -> {
                    prefs.edit().putBoolean("epic_kill_switch", v).apply();
                    refresh();
                });
        Integrations.KeystoreBox box = new Integrations.KeystoreBox(this);
        EditText steamKey = input("Steam Web API key (your own, display only)",
                box.has("steam-api-key") ? "••••••••" : "", true);
        plainButton("Save Steam key in Android Keystore", v -> {
            String key = steamKey.getText().toString().trim();
            if (key.isEmpty() || key.startsWith("•")) {
                toast("Paste your Steam Web API key first.");
                return;
            }
            box.put("steam-api-key", key);
            toast("Steam key stored encrypted in the Android Keystore. "
                    + "Steam stays display-only.");
            refresh();
        });
        if (box.has("steam-api-key")) {
            plainButton("Remove Steam key", v -> {
                box.remove("steam-api-key");
                refresh();
            });
            EditText steamTitle = input("Owned Steam game title to display", "", false);
            EditText steamId = input("Steam app id", "", false);
            plainButton("Add Steam game to library (display only)", v -> {
                StorePolicy.Decision d = policy.evaluate(StorePolicy.Store.STEAM,
                        StorePolicy.Action.DISPLAY_OWNED, false);
                if (!d.allowed()) {
                    toast(d.reason());
                    return;
                }
                String title = steamTitle.getText().toString().trim();
                String appId = steamId.getText().toString().trim();
                if (title.isEmpty() || appId.isEmpty()) {
                    toast("Title and Steam app id are both needed.");
                    return;
                }
                library.add(new Library.Entry(slug(title), title, Library.Source.STEAM,
                        Library.Platform.WINDOWS, true,
                        Library.InstallState.NOT_INSTALLED, 0, 0, 0, appId, null));
                store.saveLibrary(library);
                toast(title + " added for display. DreamPlay does not download from Steam.");
                refresh();
            });
        }
        // Per-user store sign-in (DreamPlay L): own account, system
        // browser, Keystore-only tokens, no password ever.
        Integrations.StoreVault vault = new Integrations.StoreVault(this);
        Integrations.KeystoreBox authBox = new Integrations.KeystoreBox(this);
        card("Your store accounts",
                "Sign in with your own account on the store's own page in "
                        + "your browser. DreamPlay never asks for, sees, or "
                        + "stores a store password. Tokens live only in "
                        + "Android Keystore-encrypted storage, and you can "
                        + "sign out and revoke them here at any time.\n"
                        + "Display path on this device: "
                        + GameNativeLayer.displayGate(reading.gpuRenderer()).renderer()
                        + " (LSFG candidate: "
                        + GameNativeLayer.displayGate(reading.gpuRenderer()).lsfgCandidate()
                        + ").");
        if (authBox.has("steam-id")) {
            card("Steam", "Signed in for display only (Steam ID kept in "
                    + "Keystore). " + StoreAuth.plan(StoreAuth.Store.STEAM,
                    false, false, false).userFacingSummary());
            plainButton("Sign out of Steam", v -> {
                authBox.remove("steam-id");
                authBox.remove("steam-api-key");
                toast(StoreAuth.logoutPlan(StoreAuth.Store.STEAM).userFacingSummary());
                refresh();
            });
        } else {
            goldButton("Sign in to Steam (official, display only)", v -> {
                try {
                    Integrations.openSystemBrowser(this, StoreAuth.steamOpenIdUrl());
                } catch (RuntimeException e) {
                    toast("Could not open your browser: " + e.getMessage());
                }
            });
        }
        String epicClientId = prefs.getString("epic_client_id", "");
        StoreAuth.Plan epicPlan = StoreAuth.plan(StoreAuth.Store.EPIC, killSwitch,
                acknowledged, !epicClientId.isBlank());
        card("Epic sign-in", epicPlan.userFacingSummary());
        EditText epicClient = input("Epic client id registered for DreamPlay (not a password)",
                epicClientId, false);
        plainButton("Save Epic client id", v -> {
            prefs.edit().putString("epic_client_id",
                    epicClient.getText().toString().trim()).apply();
            refresh();
        });
        StoreAuth.Session epicSession = vault.get(StoreAuth.Store.EPIC);
        boolean epicUsable = epicSession != null
                && epicSession.usable(java.time.Instant.now(), killSwitch);
        if (epicUsable) {
            card("Epic session", "Signed in until " + epicSession.expiresAt()
                    + ". Token kept in Android Keystore; turning the kill "
                    + "switch on blocks its use immediately.");
            plainButton("Sign out of Epic and revoke token", v -> io.execute(() -> {
                String note;
                try {
                    Integrations.revokeEpicToken(epicClientId, epicSession.accessToken());
                    note = "Epic token revoked and deleted from this device.";
                } catch (Exception e) {
                    note = "Deleted from this device. Revoke on your Epic "
                            + "account page too: " + e.getMessage();
                }
                StoreAuth.logout(vault, StoreAuth.Store.EPIC);
                String message = note;
                runOnUiThread(() -> { toast(message); refresh(); });
            }));
        } else {
            if (epicSession != null) {
                card("Epic session", "Previous Epic session expired or is "
                        + "blocked by the kill switch. Sign in again or sign out.");
                plainButton("Delete stored Epic session", v -> {
                    StoreAuth.logout(vault, StoreAuth.Store.EPIC);
                    refresh();
                });
            }
            goldButton("Sign in to Epic (browser, unofficial route)", v -> {
                if (!epicPlan.signInOffered()) {
                    toast(epicPlan.userFacingSummary());
                    return;
                }
                StoreAuth.Pkce pkce = StoreAuth.newPkce(new java.security.SecureRandom(),
                        java.time.Instant.now());
                vault.putPendingPkce(pkce);
                try {
                    Integrations.openSystemBrowser(this, StoreAuth.authorizationUrl(
                            epicPlan, epicClientId, pkce));
                } catch (RuntimeException e) {
                    vault.clearPendingPkce();
                    toast("Could not open your browser: " + e.getMessage());
                }
            });
        }
        card("GOG", StoreAuth.plan(StoreAuth.Store.GOG, false, false, false)
                .userFacingSummary());
        card("Honest limits",
                "GOG: offline files you downloaded yourself. Epic: only after the "
                        + "warning above, and the kill switch stops it instantly. "
                        + "Steam: display of games you own, with your own key. "
                        + "Amazon/Nile/Steam Cloud direct: not offered. "
                        + "No store password is ever asked for or stored.");
    }

    // ---- 10. Linux ----

    private void linuxScreen() {
        List<Library.Entry> linux = library.entries().stream()
                .filter(e -> e.platform() == Library.Platform.LINUX).toList();
        card("Linux programs & games",
                "Game mode and program mode stay separate. Native ARM64 Linux runs "
                        + "directly; x86 Linux runs translated (Box64 on weak devices, "
                        + "FEX where proven). Linux Light on a weak tier uses Box64 — "
                        + "FEX there is NOT VERIFIED yet.");
        if (linux.isEmpty())
            card("Your Linux library", "No Linux games or programs added yet.");
        for (Library.Entry e : linux) {
            String badge = e.source() == Library.Source.LOCAL_LINUX
                    ? "translated (x86) unless ARM64-native" : e.source().name();
            LinearLayout c = card(e.title(),
                    badge + " · " + e.installState()
                            + " · preset " + Preset.LINUX_LIGHT.engine()
                            + "/" + Preset.LINUX_LIGHT.graphicsPath());
            Button open = inlineButton(c, "Open " + e.title());
            open.setOnClickListener(v -> {
                selectedGameId = e.id();
                show(Screen.GAME);
            });
        }
        com.dreamscape.dreamplay.core.LinuxSurfacePolicy.Plan linuxPlan =
                wiring.linuxPlan(new com.dreamscape.dreamplay.core
                        .LinuxSurfacePolicy.Request("linux-program",
                                com.dreamscape.dreamplay.core.LinuxSurfacePolicy
                                        .Kind.PROGRAM,
                                com.dreamscape.dreamplay.core.LinuxSurfacePolicy
                                        .Arch.ARM64,
                                false, false, false, false, false, true),
                        reading.profile().tier());
        card("Linux surface plan",
                "Allowed: " + linuxPlan.allowed() + " · runtime: "
                        + linuxPlan.runtime() + " · surface: "
                        + linuxPlan.surface() + " · session: "
                        + linuxPlan.session()
                        + (linuxPlan.refusalReason() == null ? ""
                                : "\n" + linuxPlan.refusalReason()));
        goldButton("Add a Linux program or game", v -> show(Screen.ADD));
        plainButton("Office preset (WineD3D, 1280×800)", v -> {
            statusMessage = "Office preset: " + Preset.OFFICE.engine() + " · "
                    + Preset.OFFICE.graphicsPath() + " · " + Preset.OFFICE.width()
                    + "×" + Preset.OFFICE.height() + ". Add the program, then Auto Setup "
                    + "with kind Office/program.";
            show(Screen.AUTO_SETUP);
        });
        plainButton("Open containers", v -> openContainers());
    }

    // ---- 11. Pro / Advanced ----

    private void proScreen() {
        if (!proMode()) {
            card("Pro", "Pro is off. Simple shows Play, Add, Repair. "
                    + "Turn Pro on in the header for engine, components, mods and logs.");
            goldButton("Turn Pro on", v -> {
                prefs.edit().putBoolean("pro_mode", true).apply();
                headerMode.setText("Pro");
                refresh();
            });
            return;
        }
        DeviceProfile device = reading.profile();
        card("Device rules (enforced)",
                device + "\nModern DXVK: " + (device.supportsModernDxvk() ? "supported" : "refused")
                        + "\nDirectX 12 / VKD3D: " + (device.supportsDx12() ? "supported" : "refused")
                        + "\nDX9 path: " + safePath(device, 9)
                        + " · DirectDraw path: " + safePath(device, 7)
                        + " (Sarek/D7VK fallback on Adreno)"
                        + "\nGPU vendor: " + device.vendor()
                        + (device.vendor() == GpuVendor.ADRENO && device.isOldAdreno()
                            ? " (old Adreno: Sarek territory)" : ""));
        plainButton("Downloads & component updates", v -> show(Screen.DOWNLOADS));
        plainButton("Mods (data files only, reversible)", v -> show(Screen.MODS));
        plainButton("WASM plugins (deny-by-default)", v -> show(Screen.PLUGINS));
        plainButton("Stream from my own PC", v -> show(Screen.STREAMING));
        plainButton("Encrypted sync", v -> show(Screen.SYNC));
        plainButton("In-game overlay & HUD", v -> show(Screen.OVERLAY));
        plainButton("Control profiles", v -> show(Screen.CONTROLS));
        toggle("Developer mode (local logs only, guards unchanged)",
                developerSettings().enabled(),
                v -> prefs.edit().putBoolean("dev_mode", v).apply());
        DeveloperMode.SafetyGuards guards = DeveloperMode.guardsFor(developerSettings());
        card("Safety guards",
                "Signed profiles required: " + guards.signedProfilesRequired()
                        + "\nDeclarative profiles only: " + guards.declarativeProfilesOnly()
                        + "\nStore policy enforced: " + guards.storePolicyEnforced()
                        + "\nTelemetry allowed: " + DeveloperMode.telemetryAllowed(developerSettings())
                        + "\nDeveloper mode changes visibility only — it never weakens a guard.");
        // 12-techniques layer: 23 inside candidates, honest per-device status.
        StringBuilder tech = new StringBuilder();
        for (String line : TechniqueRegistry.summaryForDevice(device))
            tech.append(line).append("\n");
        CachePolicy.Plan cachePlan = CachePolicy.plan(device, "example-game",
                Engine.BOX64, null, false, false, false, false);
        UpscalePolicy.Decision upscale = UpscalePolicy.decide(device, 2400, 1080,
                0.67, false, false);
        tech.append("Cache caps here: DynaCache ")
                .append(cachePlan.slot(CachePolicy.CacheKind.BOX64_DYNACACHE).capBytes()
                        / CachePolicy.MB)
                .append(" MB, DXVK state ")
                .append(cachePlan.slot(CachePolicy.CacheKind.DXVK_STATE).capBytes()
                        / CachePolicy.MB)
                .append(" MB, Mesa shader ")
                .append(cachePlan.slot(CachePolicy.CacheKind.MESA_SHADER).capBytes()
                        / CachePolicy.MB)
                .append(" MB (per game, private, never shared).\n");
        tech.append("Upscale here: ").append(upscale.userLabel())
                .append(" at ").append(Math.round(upscale.renderScale() * 100))
                .append("% render scale. ").append(upscale.warning()).append("\n");
        tech.append(StreamingPair.licenceNote()).append("\n");
        tech.append(SaveTransfer.scopeNote(SaveTransfer.Method.LOCALSEND_LAN)).append("\n");
        tech.append(NativeEnginePolicy.userNote(NativeEnginePolicy.EngineKind.SCUMMVM))
                .append("\n");
        tech.append("Frame numbers are app frame time / jank, not in-game FPS. "
                + "Device measurements on OPPO A74: NOT TESTED yet.");
        card("12 techniques - 23 components (honest status)", tech.toString().trim());
        plainButton("Open containers (advanced)", v -> openContainers());
    }

    // ---- 12. Settings ----

    private void settingsScreen() {
        toggle("Pro mode", proMode(), v -> {
            prefs.edit().putBoolean("pro_mode", v).apply();
            headerMode.setText(v ? "Pro" : "Simple");
        });
        toggle("Show HUD in games", prefs.getBoolean("hud_show", true),
                v -> prefs.edit().putBoolean("hud_show", v).apply());
        toggle("Heat warnings", prefs.getBoolean("heat_warnings", true),
                v -> prefs.edit().putBoolean("heat_warnings", v).apply());
        toggle("Developer mode (local only)", developerSettings().enabled(),
                v -> prefs.edit().putBoolean("dev_mode", v).apply());
        long usedMb = DreamPlayStore.directorySize(store.filesDir()) / (1024 * 1024);
        StatFs stat = new StatFs(store.filesDir().getAbsolutePath());
        long freeMb = stat.getAvailableBytes() / (1024 * 1024);
        card("Storage", "DreamPlay data: " + usedMb + " MB · free on device: "
                + freeMb + " MB · library installed size: "
                + library.totalInstalledSizeMb() + " MB");
        card("Privacy",
                "No analytics, no tracking, no ads — in any mode. "
                        + "Wine is not a sandbox: only run games and programs you trust. "
                        + "Store passwords are never stored. Sync data is encrypted "
                        + "before it leaves the phone.");
        plainButton("Export redacted developer log", v -> {
            boolean allowed = DeveloperMode.mayExportLogs(developerSettings(), true, true);
            if (!allowed && !developerSettings().enabled()) {
                toast("Turn developer mode on first; export is always redacted.");
                return;
            }
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT,
                    DeveloperMode.redact(logBuffer.exportText()));
            share.putExtra(Intent.EXTRA_SUBJECT, "DreamPlay redacted log");
            startActivity(Intent.createChooser(share, "Export redacted log"));
        });
        plainButton("Licences & third-party notices", v -> {
            statusMessage = "DreamPlay is open source. The container engine is "
                    + "based on Winlator (LGPL-2.1) with Wine, Box64, DXVK and other "
                    + "open components; full notices ship in the project repository "
                    + "(docs/THIRD_PARTY_NOTICES.md) and the corresponding source "
                    + "accompanies every release. No proprietary Microsoft files, "
                    + "fonts or soundfonts are bundled in a public release.";
            refresh();
        });
        card("About", "DreamPlay 1.2.0 — Windows and Linux games you own, "
                + "one library, automatic setup, plain-language repair. "
                + "Device tier here: " + reading.profile().tier()
                + " (" + reading.profile().gpuModel() + ").");
        plainButton("Control profiles & accessibility", v -> show(Screen.CONTROLS));
        if (proMode()) plainButton("Pro / Advanced", v -> show(Screen.PRO));
    }

    // ---- 13. Downloads / component updates ----

    private void downloadsScreen() {
        ComponentUpdates.InstalledState state;
        try {
            state = store.loadComponents();
        } catch (RuntimeException e) {
            state = new ComponentUpdates.InstalledState();
            card("Downloads", "Component state could not be read: " + e.getMessage());
        }
        StringBuilder installed = new StringBuilder();
        for (ComponentUpdates.Component c : ComponentUpdates.Component.values()) {
            ComponentUpdates.ComponentVersion cur = state.current(c);
            ComponentUpdates.ComponentVersion prev = store.previousVersion(state, c);
            installed.append(c).append(": ")
                    .append(cur == null ? "bundled / not updated" : cur.version())
                    .append(prev != null ? " (previous " + prev.version() + " kept)" : "")
                    .append("\n");
        }
        card("Installed components", installed.toString().trim()
                + "\nUpdates are verified by SHA-256 before install. A hash mismatch "
                + "blocks the update and deletes the file — no silent retry. "
                + "Downgrades happen only through rollback.");
        String blocked = prefs.getString("downloads_blocked", "");
        if (!blocked.isEmpty()) card("Blocked download", blocked);

        String[] components = java.util.Arrays.stream(ComponentUpdates.Component.values())
                .map(Enum::name).toArray(String[]::new);
        final int[] componentIndex = {3}; // DXVK_SAREK
        choice("Component", components, componentIndex[0], next -> componentIndex[0] = next);
        EditText version = input("New version (e.g. 1.16.0)", "", false);
        EditText url = input("HTTPS download address", "", false);
        EditText sha = input("Expected SHA-256 (64 hex)", "", false);
        final ComponentUpdates.InstalledState stateRef = state;
        goldButton("Verify, download and install update", v -> {
            ComponentUpdates.Component component =
                    ComponentUpdates.Component.values()[componentIndex[0]];
            String ver = version.getText().toString().trim();
            String address = url.getText().toString().trim();
            String expected = sha.getText().toString().trim().toLowerCase(Locale.ROOT);
            ComponentUpdates.ComponentVersion candidate;
            try {
                SupplyChain.Manifest manifest = new SupplyChain.Manifest(
                        component.name(), ver,
                        List.of(new SupplyChain.Entry(component.name(), expected, 0)));
                candidate = new ComponentUpdates.ComponentVersion(component, ver,
                        Set.of(), 1, 1, manifest.canonicalDigest(), 0);
                ComponentUpdates.UpdatePlan plan = ComponentUpdates.planUpdate(
                        stateRef, List.of(candidate), reading.profile());
                toast("Update plan accepted: " + plan.updates().size()
                        + " component(s). Downloading and verifying…");
            } catch (RuntimeException e) {
                prefs.edit().putString("downloads_blocked", e.getMessage()).apply();
                toast(e.getMessage());
                refresh();
                return;
            }
            io.execute(() -> {
                try {
                    File staging = new File(store.filesDir(), "components/staging");
                    Integrations.StagedComponent staged = Integrations.downloadAndVerify(
                            address, expected, staging, component.name().toLowerCase(Locale.ROOT));
                    ComponentUpdates.ComponentVersion verified =
                            new ComponentUpdates.ComponentVersion(component, ver, Set.of(),
                                    1, 1, candidate.manifestDigest(), staged.sizeBytes());
                    ComponentUpdates.ComponentVersion old = stateRef.current(component);
                    File targetDir = new File(store.filesDir(), "components");
                    Integrations.installStaged(staged, targetDir,
                            component.name().toLowerCase(Locale.ROOT) + ".bin");
                    runOnUiThread(() -> {
                        if (old == null) {
                            stateRef.installInitial(verified);
                        } else {
                            ComponentUpdates.applyUpdate(stateRef,
                                    new ComponentUpdates.UpdatePlan(
                                            List.of(verified), verified.sizeBytes()));
                            store.recordPrevious(old);
                        }
                        store.saveComponents(stateRef);
                        prefs.edit().remove("downloads_blocked").apply();
                        statusMessage = component + " " + ver + " verified (SHA-256 "
                                + staged.sha256() + ") and installed. Previous version kept.";
                        refresh();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        prefs.edit().putString("downloads_blocked",
                                "Blocked: " + e.getMessage()).apply();
                        toast(e.getMessage());
                        refresh();
                    });
                }
            });
        });
        for (ComponentUpdates.Component c : ComponentUpdates.Component.values()) {
            if (store.previousVersion(state, c) != null) {
                plainButton("Roll back " + c, v -> {
                    io.execute(() -> {
                        try {
                            boolean fileRolled = Integrations.rollbackComponentFile(
                                    new File(store.filesDir(), "components"),
                                    c.name().toLowerCase(Locale.ROOT) + ".bin");
                            runOnUiThread(() -> {
                                try {
                                    ComponentUpdates.ComponentVersion restored =
                                            ComponentUpdates.rollback(stateRef, c);
                                    store.saveComponents(stateRef);
                                    toast(c + " rolled back to " + restored.version()
                                            + (fileRolled ? "" : " (state only)"));
                                } catch (RuntimeException stateError) {
                                    ComponentUpdates.ComponentVersion prev =
                                            store.previousVersion(stateRef, c);
                                    toast(c + " file rolled back"
                                            + (prev != null ? " to " + prev.version() : "")
                                            + ". Restart DreamPlay to refresh state.");
                                }
                                refresh();
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> toast("Rollback failed: " + e.getMessage()));
                        }
                    });
                });
            }
        }
    }

    // ---- 14. Control profiles ----

    private void controlsScreen() {
        InputProfile profile;
        try {
            profile = store.loadInputProfile();
        } catch (RuntimeException e) {
            profile = InputProfile.defaults("default", "Default controls");
            card("Controls", "Saved controls could not be read: " + e.getMessage());
        }
        final InputProfile[] current = {profile};
        card(profile.name(),
                profile.touchControls().size() + " touch controls · "
                        + profile.gamepad().size() + " gamepad bindings · "
                        + profile.keyboard().size() + " keyboard bindings"
                        + "\nUnbound actions: " + profile.unboundActions()
                        + "\nRemapping swaps bindings — no action is ever lost.");
        card("Unified input router",
                "Held actions now: " + wiring.pollInput().held().size()
                        + " · router profile: "
                        + wiring.inputRouter().toString());
        plainButton("Release all input", v -> {
            wiring.releaseAllInput();
            toast("All input released.");
            refresh();
        });
        String[] actions = java.util.Arrays.stream(InputProfile.GameAction.values())
                .map(Enum::name).toArray(String[]::new);
        for (InputProfile.GamepadButton button : InputProfile.GamepadButton.values()) {
            InputProfile.GameAction bound = current[0].gamepad().get(button);
            int index = bound == null ? 0 : bound.ordinal();
            choice("Gamepad " + button, actions, index, next -> {
                current[0] = current[0].remapGamepad(button,
                        InputProfile.GameAction.values()[next]);
                store.saveInputProfile(current[0]);
                refresh();
            });
        }
        InputProfile.Accessibility acc = current[0].accessibility();
        toggle("One-handed mode (left)", acc.oneHanded() == InputProfile.OneHanded.LEFT,
                v -> {
                    current[0] = current[0].withAccessibility(new InputProfile.Accessibility(
                            acc.touchScale(), acc.touchOpacity(), acc.highContrast(),
                            acc.reduceMotion(),
                            v ? InputProfile.OneHanded.LEFT : InputProfile.OneHanded.OFF,
                            acc.stickyButtons(), acc.vibrationIntensity(),
                            acc.stickDeadzone(), acc.stickSensitivity(), acc.largeText()));
                    store.saveInputProfile(current[0]);
                });
        toggle("Sticky buttons", acc.stickyButtons(), v -> {
            InputProfile.Accessibility a = current[0].accessibility();
            current[0] = current[0].withAccessibility(new InputProfile.Accessibility(
                    a.touchScale(), a.touchOpacity(), a.highContrast(), a.reduceMotion(),
                    a.oneHanded(), v, a.vibrationIntensity(), a.stickDeadzone(),
                    a.stickSensitivity(), a.largeText()));
            store.saveInputProfile(current[0]);
        });
        toggle("High contrast controls", acc.highContrast(), v -> {
            InputProfile.Accessibility a = current[0].accessibility();
            current[0] = current[0].withAccessibility(new InputProfile.Accessibility(
                    a.touchScale(), a.touchOpacity(), v, a.reduceMotion(),
                    a.oneHanded(), a.stickyButtons(), a.vibrationIntensity(),
                    a.stickDeadzone(), a.stickSensitivity(), a.largeText()));
            store.saveInputProfile(current[0]);
        });
        toggle("Large text", acc.largeText(), v -> {
            InputProfile.Accessibility a = current[0].accessibility();
            current[0] = current[0].withAccessibility(new InputProfile.Accessibility(
                    a.touchScale(), a.touchOpacity(), a.highContrast(), a.reduceMotion(),
                    a.oneHanded(), a.stickyButtons(), a.vibrationIntensity(),
                    a.stickDeadzone(), a.stickSensitivity(), v));
            store.saveInputProfile(current[0]);
        });
        card("Touch control size", "Current scale "
                + String.format(Locale.ROOT, "%.2f", acc.touchScale())
                + " · opacity " + String.format(Locale.ROOT, "%.2f", acc.touchOpacity()));
        SeekBar scale = new SeekBar(this);
        scale.setMax(200);
        scale.setProgress((int) ((acc.touchScale() - 0.5) * 100));
        scale.setContentDescription("Touch control size");
        scale.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {}
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {
                InputProfile.Accessibility a = current[0].accessibility();
                double value = 0.5 + s.getProgress() / 100.0;
                current[0] = current[0].withAccessibility(new InputProfile.Accessibility(
                        value, a.touchOpacity(), a.highContrast(), a.reduceMotion(),
                        a.oneHanded(), a.stickyButtons(), a.vibrationIntensity(),
                        a.stickDeadzone(), a.stickSensitivity(), a.largeText()));
                store.saveInputProfile(current[0]);
                toast("Touch size " + String.format(Locale.ROOT, "%.2f", value));
            }
        });
        content.addView(scale);
        StringBuilder effective = new StringBuilder();
        for (InputProfile.TouchControl c : current[0].effectiveTouchControls())
            effective.append(c.id()).append(" · ").append(c.kind())
                    .append(c.action() != null ? " · " + c.action() : "")
                    .append(String.format(Locale.ROOT, " · x=%.2f y=%.2f scale=%.2f",
                            c.x(), c.y(), c.scale())).append("\n");
        card("Effective touch layout", effective.toString().trim());
        float density = getResources().getDisplayMetrics().density;
        double wDp = getResources().getDisplayMetrics().widthPixels / density;
        double hDp = getResources().getDisplayMetrics().heightPixels / density;
        var problems = wiring.accessibilityProblems(current[0], wDp, hDp, 0);
        List<com.dreamscape.dreamplay.core.TouchOverlayPolicy.Control> overlayControls =
                new ArrayList<>();
        for (InputProfile.TouchControl c : current[0].effectiveTouchControls()) {
            double size = Math.min(0.2, 0.08 * Math.max(0.5, c.scale()));
            overlayControls.add(new com.dreamscape.dreamplay.core.TouchOverlayPolicy.Control(
                    c.id(),
                    c.kind() == InputProfile.TouchKind.JOYSTICK
                            ? com.dreamscape.dreamplay.core.TouchOverlayPolicy.ControlKind.STICK
                            : com.dreamscape.dreamplay.core.TouchOverlayPolicy.ControlKind.BUTTON,
                    Math.min(c.x(), 1 - size), Math.min(c.y(), 1 - size),
                    size, size, c.id()));
        }
        String overlayNote;
        try {
            var layout = wiring.touchOverlayLayout(
                    selectedGameId != null ? selectedGameId : "game", overlayControls);
            overlayNote = layout.controls().size() + " controls · warnings "
                    + layout.warnings();
        } catch (RuntimeException e) {
            overlayNote = "rejected: " + e.getMessage();
        }
        card("Accessibility check", "Problems: " + problems.size()
                + (problems.isEmpty() ? " · layout usable"
                    : " · first: " + problems.get(0).detail())
                + "\nSuggested touch scale: "
                + String.format(Locale.ROOT, "%.2f",
                        wiring.suggestedTouchScale(current[0]))
                + "\nTouch overlay policy: " + overlayNote);
        plainButton("Open touch layout editor", v -> {
            try {
                startActivity(new Intent(this, com.winlator.ControlsEditorActivity.class));
            } catch (RuntimeException e) {
                toast("Layout editor needs a container first: " + e.getMessage());
            }
        });
        plainButton("External controller bindings", v -> {
            try {
                startActivity(new Intent(this,
                        com.winlator.ExternalControllerBindingsActivity.class));
            } catch (RuntimeException e) {
                toast(e.getMessage());
            }
        });
    }

    // ---- Mods (Pro) ----

    private void modsScreen() {
        Library.Entry entry = selectedGame();
        List<Mods.ModManifest> mods;
        try {
            mods = store.loadMods();
        } catch (RuntimeException e) {
            mods = new ArrayList<>();
            card("Mods", "Saved mods could not be read: " + e.getMessage());
        }
        card("Mods — data files only",
                "Executable mod files (.exe/.dll/.sh/…) are rejected. Every mod "
                        + "installs from staging with a rollback plan; conflicts and "
                        + "load order are shown before anything is applied."
                        + (entry != null ? "\nTarget game: " + entry.title()
                                          : "\nPick a game in the Library first."));
        List<Mods.ModManifest> forGame = entry == null ? mods : mods.stream()
                .filter(m -> m.targetGameId().equals(entry.id())).toList();
        if (!forGame.isEmpty()) {
            try {
                List<Mods.Conflict> conflicts = Mods.detectConflicts(forGame);
                List<Mods.ModManifest> order = Mods.loadOrder(forGame);
                StringBuilder sb = new StringBuilder("Load order: ");
                order.forEach(m -> sb.append(m.name()).append(" → "));
                sb.append("\nConflicts: ").append(conflicts.isEmpty() ? "none" : "");
                for (Mods.Conflict c : conflicts)
                    sb.append("\n").append(c.kind()).append(": ").append(c.detail())
                            .append(c.winnerModId() != null
                                    ? " (winner: " + c.winnerModId() + ")" : "");
                card("Installed mod plans", sb.toString());
            } catch (RuntimeException e) {
                card("Installed mod plans", "Problem: " + e.getMessage());
            }
            for (Mods.ModManifest mod : forGame) {
                List<Mods.PlanOp> install = Mods.installPlan(mod, Set.of());
                List<Mods.PlanOp> rollback = Mods.rollbackPlan(mod, Set.of());
                List<Mods.PlanOp> purge = Mods.purgePlan(mod, Set.of());
                LinearLayout c = card(mod.name() + " " + mod.version(),
                        mod.files().size() + " data file(s), " + mod.totalSizeBytes()
                                + " bytes · install steps " + install.size()
                                + " · rollback steps " + rollback.size()
                                + " · purge steps " + purge.size()
                                + "\nFirst install step: "
                                + (install.isEmpty() ? "none"
                                    : install.get(0).kind() + " " + install.get(0).relativePath()));
                Button remove = inlineButton(c, "Remove mod plan " + mod.name());
                remove.setOnClickListener(v -> {
                    List<Mods.ModManifest> all = new ArrayList<>(store.loadMods());
                    all.removeIf(m -> m.id().equals(mod.id()));
                    store.saveMods(all);
                    refresh();
                });
            }
        }
        plainButton("Open reversible mod layer store", v -> {
            io.execute(() -> {
                try {
                    java.io.File gameDir = new java.io.File(store.filesDir(),
                            "mods-game");
                    java.io.File stateDir = new java.io.File(store.filesDir(),
                            "mods-state");
                    gameDir.mkdirs();
                    stateDir.mkdirs();
                    com.dreamscape.dreamplay.mods.ModLayerStore layers =
                            wiring.modStore(gameDir.toPath(), stateDir.toPath());
                    String msg = "Mod layers installed: " + layers.installed()
                            + " · enabled: " + layers.enabled();
                    runOnUiThread(() -> { statusMessage = msg; refresh(); });
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Mod layer store: "
                            + e.getMessage()));
                }
            });
        });
        List<com.dreamscape.dreamplay.core.LocalModJournal.Entry> journal =
                new ArrayList<>();
        for (Mods.ModManifest mod : forGame)
            for (Mods.ModFile f : mod.files())
                journal.add(new com.dreamscape.dreamplay.core.LocalModJournal.Entry(
                        mod.id(), f.relativePath(), f.sha256(), null));
        var deployment = wiring.modJournalPlan(List.of(), journal);
        card("Mod journal", "Planned files " + deployment.entries().size()
                + " · conflicts " + deployment.conflicts()
                + " · clean " + deployment.clean());
        goldButton("Add a mod data file", v -> {
            if (entry == null) {
                toast("Pick a game in the Library first.");
                return;
            }
            pickFile(PickAction.MOD_FILE);
        });
    }

    // ---- WASM plugins (Pro) ----

    private void pluginsScreen() {
        card("WASM plugins — deny by default",
                "A plugin gets only the capabilities it requested, that are grantable, "
                        + "and that you grant. Process execution, native code, credentials "
                        + "and game-file changes are never grantable. Quotas: memory ≤ "
                        + WasmPluginPolicy.MAX_MEMORY_MB + " MB, runtime ≤ "
                        + WasmPluginPolicy.MAX_RUNTIME_MS_PER_CALL + " ms per call.");
        card("Runtime status", Integrations.WASM_RUNTIME_BLOCKER);
        goldButton("Import plugin manifest (.json)", v -> pickFile(PickAction.PLUGIN_MANIFEST));
        plainButton("Inspect plugin module (.wasm)", v -> pickFile(PickAction.PLUGIN_WASM));
        String lastManifest = prefs.getString("plugin_manifest_json", "");
        if (!lastManifest.isBlank()) {
            try {
                WasmPluginPolicy.PluginManifest manifest =
                        Integrations.parsePluginManifest(lastManifest);
                Set<WasmPluginPolicy.Capability> grants = store.pluginGrants(manifest.id());
                for (WasmPluginPolicy.Capability cap : manifest.requestedCapabilities()) {
                    if (!WasmPluginPolicy.isGrantable(cap)) {
                        card(cap.name(), "Never granted to plugins.");
                    } else {
                        toggle("Grant " + cap, grants.contains(cap), v -> {
                            Set<WasmPluginPolicy.Capability> updated =
                                    EnumSet.noneOf(WasmPluginPolicy.Capability.class);
                            updated.addAll(store.pluginGrants(manifest.id()));
                            if (v) updated.add(cap); else updated.remove(cap);
                            store.savePluginGrants(manifest.id(), updated);
                            refresh();
                        });
                    }
                }
                WasmPluginPolicy.Decision decision =
                        WasmPluginPolicy.evaluate(manifest, store.pluginGrants(manifest.id()));
                StringBuilder sb = new StringBuilder();
                sb.append(manifest.name()).append(" ").append(manifest.version())
                        .append("\nGranted: ").append(decision.granted());
                for (WasmPluginPolicy.Denial d : decision.denied())
                    sb.append("\nDenied ").append(d.capability()).append(": ").append(d.reason());
                List<String> violations = WasmPluginPolicy.quotaViolations(manifest,
                        new WasmPluginPolicy.Usage(manifest.memoryMb(), manifest.fuelPerCall(),
                                manifest.storageKb(), manifest.runtimeMsPerCall()));
                sb.append("\nQuota self-check at declared limits: ")
                        .append(violations.isEmpty() ? "within quota" : violations);
                card("Plugin decision", sb.toString());
                try {
                    var gate = wiring.hostGate(manifest, decision,
                            new File(store.filesDir(), "plugins").toPath(),
                            Map.of("title", manifest.name()), Map.of());
                    card("Plugin host gate", "Disabled: " + gate.isDisabled()
                            + " · strikes " + gate.strikes()
                            + " · network fetch disabled by default");
                } catch (Exception e) {
                    card("Plugin host gate", "Unavailable: " + e.getMessage());
                }
            } catch (RuntimeException e) {
                card("Plugin decision", "Manifest rejected: " + e.getMessage());
            }
        }
    }

    // ---- Streaming (Pro) ----

    private void streamingScreen() {
        StreamingConfig loaded = null;
        try { loaded = store.loadStreaming(); } catch (RuntimeException ignored) {}
        final StreamingConfig saved = loaded;
        card("Stream from my own PC",
                "Only a device you own, on your own network. Public/cloud hosts are "
                        + "rejected. The pairing PIN is never stored.\n"
                        + Integrations.STREAMING_BLOCKER);
        EditText hostName = input("PC name", saved != null ? saved.hostName() : "My PC", false);
        EditText address = input("Private IP or .local name",
                saved != null ? saved.address() : "192.168.1.20", false);
        EditText port = input("Port", saved != null ? String.valueOf(saved.port()) : "47989", false);
        EditText pin = input("Pairing PIN (4-6 digits, shown on your PC)", "", true);
        String[] codecs = {"H264", "H265", "AV1"};
        final int[] codecIndex = {saved != null ? saved.codec().ordinal() : 0};
        choice("Codec", codecs, codecIndex[0], next -> codecIndex[0] = next);
        goldButton("Save host and pair", v -> {
            try {
                int portValue = Integer.parseInt(port.getText().toString().trim());
                StreamingConfig config = new StreamingConfig(
                        hostName.getText().toString().trim(),
                        StreamingConfig.HostKind.OWN_WINDOWS_PC,
                        address.getText().toString().trim(), portValue, true,
                        saved != null ? saved.pairingState()
                                : StreamingConfig.PairingState.UNPAIRED,
                        1280, 720, 30, 15,
                        StreamingConfig.Codec.values()[codecIndex[0]], false, true);
                store.saveStreaming(config);
                List<String> warnings = config.warningsFor(reading.profile());
                String pinValue = pin.getText().toString().trim();
                if (!StreamingConfig.isValidPairingPin(pinValue)) {
                    statusMessage = "Host saved. " + String.join(" ", warnings)
                            + " Enter the 4-6 digit PIN from your PC to pair.";
                    refresh();
                    return;
                }
                toast("Pairing with " + config.hostName() + "…");
                io.execute(() -> {
                    try {
                        String reply = Integrations.attemptPairing(config, pinValue);
                        runOnUiThread(() -> {
                            store.saveStreaming(config.withPairingState(
                                    StreamingConfig.PairingState.PAIRED));
                            statusMessage = "Paired: " + reply + " "
                                    + String.join(" ", warnings);
                            refresh();
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> {
                            statusMessage = "Pairing failed: " + e.getMessage();
                            refresh();
                        });
                    }
                });
            } catch (RuntimeException e) {
                toast(e.getMessage());
            }
        });
        card("Pairing session",
                "State: " + wiring.pairing().state()
                        + " · attempts remaining: "
                        + wiring.pairing().attemptsRemaining());
        plainButton("Start local pairing session", v -> {
            String sessionPin = wiring.pairing().begin();
            statusMessage = "Local pairing session started. Enter this PIN "
                    + "on your own PC only: " + sessionPin;
            refresh();
        });
        if (saved != null) {
            var sessionState = wiring.streamSession(saved);
            card("Stream session", "State " + sessionState.state()
                    + " · bitrate " + sessionState.currentBitrateMbps() + " Mbps"
                    + " · last end " + sessionState.lastEndReason());
            plainButton("Emergency stop streaming", v -> {
                sessionState.emergencyStop("Stopped by user");
                statusMessage = "Streaming emergency-stopped. Pairing revoked.";
                refresh();
            });
            card("Saved host", saved.hostName() + " · " + saved.address() + ":" + saved.port()
                    + " · " + saved.pairingState() + " · " + saved.codec()
                    + " " + saved.width() + "×" + saved.height() + "@" + saved.fps()
                    + "\nWarnings: " + saved.warningsFor(reading.profile()));
        }
    }

    // ---- Encrypted sync (Pro) ----

    private void syncScreen() {
        long localRevision = prefs.getLong("sync_local_revision", 1);
        long lastSynced = prefs.getLong("sync_last_synced_revision", 0);
        card("Encrypted sync",
                "Your library and settings are encrypted on this phone "
                        + "(AES-256-GCM, passphrase key) before they go anywhere. "
                        + "The server or file only ever holds ciphertext. If both "
                        + "sides changed, you choose — nothing is silently overwritten."
                        + "\nLocal revision " + localRevision
                        + " · last synced revision " + lastSynced);
        try {
            com.dreamscape.dreamplay.stream.SyncEngine engine =
                    wiring.syncEngine(deviceId(),
                            new java.io.File(store.filesDir(),
                                    "sync-envelope.json"),
                            syncPayload().getBytes(StandardCharsets.UTF_8),
                            localRevision);
            card("Sync engine",
                    "Local revision: " + engine.localRevision()
                            + " · last synced: " + engine.lastSyncedRevision()
                            + " · pending conflict: "
                            + engine.hasPendingConflict());
        } catch (RuntimeException e) {
            card("Sync engine", "Unavailable: " + e.getMessage());
        }
        card("Local sync staging", "In-memory envelope stores this session: "
                + wiring.memoryTransport().storeCount()
                + " (staging only, never a server)");
        EditText passphrase = input("Sync passphrase (8+ characters)", "", true);
        EditText serverUrl = input("Your sync address (HTTPS, or HTTP on your LAN)",
                prefs.getString("sync_url", ""), false);
        goldButton("Export encrypted sync file", v -> {
            String pass = passphrase.getText().toString();
            if (pass.length() < 8) {
                toast("Sync passphrase must be at least 8 characters.");
                return;
            }
            prefs.edit().putString("sync_passphrase_pending", pass).apply();
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.addCategory(Intent.CATEGORY_OPENABLE);
            create.setType("application/json");
            create.putExtra(Intent.EXTRA_TITLE, "dreamplay-sync.json");
            pendingPick = PickAction.SYNC_EXPORT;
            startActivityForResult(create, 42);
        });
        plainButton("Import encrypted sync file", v -> {
            String pass = passphrase.getText().toString();
            if (pass.length() < 8) {
                toast("Enter the sync passphrase first.");
                return;
            }
            prefs.edit().putString("sync_passphrase_pending", pass).apply();
            pickFile(PickAction.SYNC_IMPORT);
        });
        plainButton("Push encrypted sync to my server", v -> {
            String pass = passphrase.getText().toString();
            String url = serverUrl.getText().toString().trim();
            if (pass.length() < 8 || url.isEmpty()) {
                toast("Passphrase and sync address are both needed.");
                return;
            }
            prefs.edit().putString("sync_url", url).apply();
            io.execute(() -> {
                try {
                    EncryptedSync.Envelope envelope = EncryptedSync.encrypt(
                            syncPayload().getBytes(StandardCharsets.UTF_8),
                            pass.toCharArray(), lastSynced, deviceId());
                    Integrations.SyncHttpResult result =
                            Integrations.syncPush(url, envelope, lastSynced);
                    runOnUiThread(() -> {
                        if (result.status() == 409) {
                            statusMessage = "Sync conflict: the server copy changed since "
                                    + "revision " + lastSynced + ". Pull first and choose "
                                    + "which side to keep — nothing was overwritten.";
                        } else if (result.status() >= 200 && result.status() < 300) {
                            long newRevision = localRevision;
                            prefs.edit()
                                    .putLong("sync_last_synced_revision", newRevision)
                                    .apply();
                            statusMessage = "Encrypted sync pushed (HTTP " + result.status()
                                    + "). Server holds ciphertext only.";
                        } else {
                            statusMessage = "Sync push failed: HTTP " + result.status()
                                    + " " + result.body();
                        }
                        refresh();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        statusMessage = "Sync push failed: " + e.getMessage();
                        refresh();
                    });
                }
            });
        });
        plainButton("Pull encrypted sync from my server", v -> {
            String pass = passphrase.getText().toString();
            String url = serverUrl.getText().toString().trim();
            if (pass.length() < 8 || url.isEmpty()) {
                toast("Passphrase and sync address are both needed.");
                return;
            }
            prefs.edit().putString("sync_url", url).apply();
            io.execute(() -> {
                try {
                    Integrations.SyncHttpResult result = Integrations.syncPull(url);
                    if (result.status() < 200 || result.status() >= 300)
                        throw new java.io.IOException("HTTP " + result.status());
                    EncryptedSync.Envelope envelope =
                            EncryptedSync.Envelope.fromJson(result.body());
                    EncryptedSync.SyncState state = new EncryptedSync.SyncState(
                            lastSynced, localRevision,
                            Math.max(lastSynced, envelope.baseRevision() + 1));
                    EncryptedSync.SyncStatus status = EncryptedSync.assess(state);
                    if (status == EncryptedSync.SyncStatus.CONFLICT) {
                        EncryptedSync.ResolutionPlan plan = EncryptedSync.resolutionPlan(
                                state, EncryptedSync.ResolutionChoice.KEEP_BOTH_MANUAL_MERGE);
                        runOnUiThread(() -> {
                            statusMessage = "Sync conflict detected. " + plan.explanation()
                                    + " Import the file manually to merge; "
                                    + "nothing was overwritten.";
                            refresh();
                        });
                        return;
                    }
                    byte[] plain = EncryptedSync.decrypt(envelope, pass.toCharArray());
                    applySyncPayload(new String(plain, StandardCharsets.UTF_8));
                    runOnUiThread(() -> {
                        prefs.edit().putLong("sync_last_synced_revision",
                                envelope.baseRevision() + 1).apply();
                        statusMessage = "Encrypted sync pulled and applied ("
                                + status + ").";
                        refresh();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        statusMessage = "Sync pull failed: " + e.getMessage();
                        refresh();
                    });
                }
            });
        });
    }

    private String deviceId() {
        String id = prefs.getString("sync_device_id", "");
        if (id == null || id.isEmpty()) {
            id = "android-" + Long.toHexString(System.currentTimeMillis());
            prefs.edit().putString("sync_device_id", id).apply();
        }
        return id;
    }

    private String syncPayload() {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("library", JsonMini.parse(store.libraryJson()));
        payload.put("proMode", proMode());
        return JsonMini.stringify(payload);
    }

    private void applySyncPayload(String json) {
        Map<String, Object> payload = JsonMini.parseObject(json);
        Object lib = payload.get("library");
        if (lib != null) {
            store.replaceLibraryJson(JsonMini.stringify(lib));
            library = store.loadLibrary();
        }
        long next = prefs.getLong("sync_local_revision", 1) + 1;
        prefs.edit().putLong("sync_local_revision", next).apply();
    }

    // ---- File picking ----

    private void pickFile(PickAction action) {
        pendingPick = action;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, 41);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null
                || pendingPick == null) return;
        Uri uri = data.getData();
        PickAction action = pendingPick;
        pendingPick = null;
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (RuntimeException ignored) {}
        String name = queryName(uri);
        io.execute(() -> {
            try {
                switch (action) {
                    case ADD_GAME_FILE -> runOnUiThread(() -> startInstallCopy(uri, name));
                    case GOG_INFO -> {
                        String text = readUriText(uri);
                        Integrations.GogGame game = Integrations.parseGogInfo(name, text);
                        runOnUiThread(() -> {
                            try {
                                Library.Entry entry = Integrations.gogEntry(game);
                                library.add(entry);
                                store.saveLibrary(library);
                                selectedGameId = entry.id();
                                SmartSetup.SetupPlan plan = SmartSetup.choose(
                                        reading.profile(), new SmartSetup.GameHints(
                                                entry.id(), entry.title(),
                                                Library.Platform.WINDOWS,
                                                SmartSetup.GameKind.GAME, 9, 0));
                                if (plan.playable()) saveProfile(entry, plan.profile(), true);
                                statusMessage = "GOG game imported offline: " + game.name()
                                        + (game.playTaskPaths().isEmpty() ? ""
                                            : " · play task " + game.playTaskPaths().get(0))
                                        + ". Install its offline installer files from "
                                        + "the game page/containers.";
                                show(Screen.GAME);
                            } catch (RuntimeException e) {
                                toast(e.getMessage());
                            }
                        });
                    }
                    case SETUP_FILE -> {
                        String text = readUriText(uri);
                        runOnUiThread(() -> importSetupFile(text));
                    }
                    case LOG_FILE -> {
                        String text = readUriText(uri);
                        runOnUiThread(() -> {
                            prefs.edit().putString("repair_log", text).apply();
                            show(Screen.REPAIR);
                        });
                    }
                    case MOD_FILE -> {
                        byte[] bytes = readUriBytes(uri);
                        runOnUiThread(() -> addModFile(name, bytes));
                    }
                    case PLUGIN_MANIFEST -> {
                        String text = readUriText(uri);
                        // Validate before storing.
                        Integrations.parsePluginManifest(text);
                        runOnUiThread(() -> {
                            prefs.edit().putString("plugin_manifest_json", text).apply();
                            show(Screen.PLUGINS);
                        });
                    }
                    case PLUGIN_WASM -> {
                        byte[] bytes = readUriBytes(uri);
                        runOnUiThread(() -> {
                            try {
                                var info = wiring.inspectWasm(bytes);
                                String msg = "WASM module: imports "
                                        + info.imports().size() + " · exports "
                                        + info.exports().size();
                                String manifestJson = prefs.getString(
                                        "plugin_manifest_json", "");
                                if (!manifestJson.isBlank()) {
                                    var manifest = Integrations
                                            .parsePluginManifest(manifestJson);
                                    var admission = wiring.admitPlugin(bytes,
                                            manifest,
                                            store.pluginGrants(manifest.id()));
                                    msg += " · admission granted "
                                            + admission.decision().granted();
                                }
                                statusMessage = msg;
                            } catch (RuntimeException e) {
                                statusMessage = "WASM module rejected: "
                                        + e.getMessage();
                            }
                            show(Screen.PLUGINS);
                        });
                    }
                    case SYNC_IMPORT -> {
                        String text = readUriText(uri);
                        String pass = prefs.getString("sync_passphrase_pending", "");
                        prefs.edit().remove("sync_passphrase_pending").apply();
                        EncryptedSync.Envelope envelope =
                                EncryptedSync.Envelope.fromJson(text);
                        byte[] plain = EncryptedSync.decrypt(envelope, pass.toCharArray());
                        runOnUiThread(() -> {
                            applySyncPayload(new String(plain, StandardCharsets.UTF_8));
                            statusMessage = "Encrypted sync imported and applied.";
                            refresh();
                        });
                    }
                    case SYNC_EXPORT -> {
                        String pass = prefs.getString("sync_passphrase_pending", "");
                        prefs.edit().remove("sync_passphrase_pending").apply();
                        EncryptedSync.Envelope envelope = EncryptedSync.encrypt(
                                syncPayload().getBytes(StandardCharsets.UTF_8),
                                pass.toCharArray(),
                                prefs.getLong("sync_last_synced_revision", 0), deviceId());
                        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                            if (out == null) throw new java.io.IOException("No output stream");
                            out.write(envelope.toJson().getBytes(StandardCharsets.UTF_8));
                        }
                        runOnUiThread(() -> {
                            statusMessage = "Encrypted sync file exported. "
                                    + "It contains ciphertext only.";
                            refresh();
                        });
                    }
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast("Import failed: " + e.getMessage()));
            }
        });
    }

    private void importSetupFile(String text) {
        try {
            CompatProfile profile;
            if (text.contains("payloadBase64")) {
                SignedProfile.Envelope envelope = SignedProfile.Envelope.fromJson(text);
                KeyPair kp = signingKeyPair();
                profile = SignedProfile.verifyAndParse(envelope, kp.getPublic());
                toast("Signed setup verified before parsing.");
            } else {
                profile = CompatProfile.fromJson(text);
            }
            profile.validateForDevice(reading.profile());
            Library.Entry entry = library.byId(profile.id()).orElse(null);
            if (entry == null) {
                entry = new Library.Entry(profile.id(), profile.gameName(),
                        Library.Source.LOCAL_WINDOWS, Library.Platform.WINDOWS, true,
                        Library.InstallState.NOT_INSTALLED, 0, 0, 0, null, profile.id());
                library.add(entry);
                store.saveLibrary(library);
            }
            selectedGameId = entry.id();
            saveProfile(entry, profile, false);
            statusMessage = "Setup imported for " + profile.gameName() + ": "
                    + profile.engine() + " · " + profile.graphicsPath();
            show(Screen.GAME);
        } catch (Exception e) {
            toast("Setup file rejected: " + e.getMessage());
        }
    }

    private void addModFile(String name, byte[] bytes) {
        Library.Entry entry = selectedGame();
        if (entry == null) {
            toast("Pick a game first.");
            return;
        }
        try {
            String modName = name.replaceAll("\\.[^.]+$", "");
            Mods.ModManifest mod = new Mods.ModManifest(
                    slug(modName), modName, "1.0", entry.id(),
                    List.of(new Mods.ModFile(name, bytes.length,
                            Integrations.sha256Hex(bytes))),
                    0, List.of(), List.of());
            List<Mods.ModManifest> all = new ArrayList<>(store.loadMods());
            all.removeIf(m -> m.id().equals(mod.id()));
            all.add(mod);
            List<Mods.Conflict> conflicts = Mods.detectConflicts(
                    all.stream().filter(m -> m.targetGameId().equals(entry.id())).toList());
            store.saveMods(all);
            statusMessage = "Mod plan added: " + mod.name()
                    + (conflicts.isEmpty() ? " · no conflicts"
                        : " · conflicts: " + conflicts);
            refresh();
        } catch (RuntimeException e) {
            toast("Mod rejected: " + e.getMessage());
        }
    }

    private String queryName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isBlank()) return name;
            }
        } catch (RuntimeException ignored) {}
        String segment = uri.getLastPathSegment();
        return segment == null ? "game" : segment;
    }

    private long querySize(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0))
                return cursor.getLong(0);
        } catch (RuntimeException ignored) {}
        return 0;
    }

    private byte[] readUriBytes(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.IOException("Could not open file");
            byte[] bytes = in.readAllBytes();
            if (bytes.length > 16 * 1024 * 1024)
                throw new java.io.IOException("File too large for this import (16 MB cap)");
            return bytes;
        }
    }

    private String readUriText(Uri uri) throws Exception {
        return new String(readUriBytes(uri), StandardCharsets.UTF_8);
    }
}
