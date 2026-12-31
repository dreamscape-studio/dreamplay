package com.dreamscape.dreamplay;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.dreamscape.dreamplay.core.EncryptedSync;
import com.dreamscape.dreamplay.core.JsonMini;
import com.dreamscape.dreamplay.core.Library;
import com.dreamscape.dreamplay.core.StoreAuth;
import com.dreamscape.dreamplay.core.StreamingConfig;
import com.dreamscape.dreamplay.core.SupplyChain;
import com.dreamscape.dreamplay.core.VaultCrypto;
import com.dreamscape.dreamplay.core.WasmPluginPolicy;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Android forms of the integration proofs (staging integrations lane):
 * GOG offline import, encrypted sync transport, component updater with
 * hash verification + rollback staging, own-device streaming pairing,
 * WASM plugin manifest/policy, and Keystore-backed secret storage.
 *
 * <p>Honest blockers (see docs/INTEGRATIONS-ANDROID.md): no WASM runtime
 * is bundled (policy is enforced, execution is refused), and streaming
 * video decode / a Sunshine-Moonlight client is not bundled (pairing
 * contract + config only). Nothing here opens an account or spends money.
 */
public final class Integrations {
    private Integrations() {}

    public static final String WASM_RUNTIME_BLOCKER =
            "No WASM runtime is bundled in this build, so plugins cannot run yet. "
            + "Their manifests and capability grants are checked and stored; "
            + "execution stays refused until an isolated runtime (own process, "
            + "deny-by-default imports, fuel/memory quotas) is vendored with a "
            + "pinned licence. Policy is enforced now so no grant can widen later.";

    public static final String STREAMING_BLOCKER =
            "Pairing and host config work here; live video decode does not. "
            + "A Sunshine/Moonlight-class client (GPL-3.0) is not bundled, and "
            + "MediaCodec decode + input injection need real-device testing. "
            + "Until then this screen pairs and validates, and says so.";

    // ---- GOG offline import ----

    public record GogGame(String gameId, String name, List<String> playTaskPaths) {}

    /**
     * Parse a {@code goggame-<id>.info} file the user obtained from GOG
     * themselves. Executes nothing. Rejects id mismatch and path traversal
     * in play tasks, matching the staging proof.
     */
    public static GogGame parseGogInfo(String fileName, String jsonText) {
        Map<String, Object> m = JsonMini.parseObject(jsonText);
        Object idObj = m.get("gameId");
        String gameId = idObj instanceof Number n ? String.valueOf(n.longValue())
                : idObj instanceof String s ? s : "";
        if (gameId.isBlank()) throw new IllegalArgumentException("GOG info file has no gameId");
        String expected = "goggame-" + gameId + ".info";
        if (fileName != null && !fileName.isBlank()
                && !fileName.toLowerCase(java.util.Locale.ROOT).endsWith(expected))
            throw new IllegalArgumentException(
                    "File name " + fileName + " does not match gameId " + gameId
                    + " (expected " + expected + ")");
        String name = m.get("name") instanceof String s && !s.isBlank() ? s : "GOG game " + gameId;
        List<String> tasks = new ArrayList<>();
        if (m.get("playTasks") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> task && task.get("path") instanceof String path) {
                    String normalized = path.replace('\\', '/');
                    if (normalized.startsWith("/") || normalized.contains("../")
                            || normalized.equals("..") || normalized.matches("^[A-Za-z]:/.*"))
                        throw new IllegalArgumentException(
                                "GOG play task path escapes the game folder: " + path);
                    tasks.add(path);
                }
            }
        }
        return new GogGame(gameId, name, List.copyOf(tasks));
    }

    public static Library.Entry gogEntry(GogGame game) {
        return new Library.Entry("gog-" + game.gameId(), game.name(),
                Library.Source.GOG, Library.Platform.WINDOWS, true,
                Library.InstallState.NOT_INSTALLED, 0, 0, 0, game.gameId(), null);
    }

    /** Validate a GOG offline installer set: setup_*.exe plus sequential .bin parts. */
    public static void validateGogInstallerSet(List<String> fileNames) {
        boolean hasExe = false;
        List<Integer> bins = new ArrayList<>();
        for (String name : fileNames) {
            String low = name.toLowerCase(java.util.Locale.ROOT);
            String base = low.substring(low.lastIndexOf('/') + 1);
            if (base.startsWith("setup_") && base.endsWith(".exe")) hasExe = true;
            java.util.regex.Matcher mm = java.util.regex.Pattern
                    .compile(".*-(\\d+)\\.bin$").matcher(base);
            if (mm.matches()) bins.add(Integer.parseInt(mm.group(1)));
            else if (base.endsWith(".bin")) bins.add(0);
        }
        if (!hasExe)
            throw new IllegalArgumentException("No setup_*.exe installer found in the set");
        bins.sort(Integer::compareTo);
        for (int i = 0; i < bins.size(); i++)
            if (bins.get(i) != i && !(i == 0 && bins.get(i) == 1))
                throw new IllegalArgumentException(
                        "GOG installer parts are missing or out of sequence: " + bins);
    }

    // ---- Encrypted sync transport (user's own server/storage) ----

    public record SyncHttpResult(int status, String body) {}

    private static void requireSyncUrl(String url) {
        URL u;
        try { u = new URL(url); } catch (Exception e) {
            throw new IllegalArgumentException("Sync address is not a valid URL: " + url);
        }
        if ("https".equalsIgnoreCase(u.getProtocol())) return;
        if ("http".equalsIgnoreCase(u.getProtocol())) {
            String host = u.getHost();
            // Plain HTTP only to the user's own LAN/localhost; ciphertext is
            // still AES-GCM encrypted, but metadata deserves TLS off-LAN.
            try {
                StreamingConfig.validateAddressForSync(host);
                return;
            } catch (IllegalArgumentException notLocal) {
                throw new IllegalArgumentException(
                        "Plain HTTP sync is only allowed to your own local network; "
                        + "use HTTPS for anything else.");
            }
        }
        throw new IllegalArgumentException("Sync address must be HTTPS (or HTTP on your LAN)");
    }

    /** Upload ciphertext envelope JSON. Server sees ciphertext only. */
    public static SyncHttpResult syncPush(String url, EncryptedSync.Envelope envelope,
                                          long expectedRevision) throws IOException {
        requireSyncUrl(url);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("PUT");
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(15_000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("If-Match", "\"rev-" + expectedRevision + "\"");
        byte[] body = envelope.toJson().getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = conn.getOutputStream()) { out.write(body); }
        return readResult(conn);
    }

    public static SyncHttpResult syncPull(String url) throws IOException {
        requireSyncUrl(url);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(15_000);
        return readResult(conn);
    }

    private static SyncHttpResult readResult(HttpURLConnection conn) throws IOException {
        int status = conn.getResponseCode();
        InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = "";
        if (in != null) {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
                body = sb.toString();
            }
        }
        conn.disconnect();
        return new SyncHttpResult(status, body);
    }

    // ---- Component updater: download, verify, stage, keep previous ----

    public record StagedComponent(File stagedFile, String sha256, long sizeBytes) {}

    /**
     * Download a component file to staging and verify it against the
     * expected SHA-256 (core {@link SupplyChain}). A hash mismatch deletes
     * the staged file and throws — blocked, never silently retried.
     */
    public static StagedComponent downloadAndVerify(String url, String expectedSha256,
                                                    File stagingDir, String fileName)
            throws IOException {
        if (expectedSha256 == null || !expectedSha256.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Expected SHA-256 must be 64 lowercase hex chars");
        URL u = new URL(url);
        if (!"https".equalsIgnoreCase(u.getProtocol()))
            throw new IllegalArgumentException("Component downloads must use HTTPS");
        stagingDir.mkdirs();
        File staged = new File(stagingDir, fileName + ".staging");
        HttpURLConnection conn = (HttpURLConnection) u.openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(60_000);
        if (conn.getResponseCode() != 200)
            throw new IOException("Download failed: HTTP " + conn.getResponseCode());
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (Exception e) { throw new IllegalStateException(e); }
        long total = 0;
        try (InputStream in = conn.getInputStream();
             FileOutputStream out = new FileOutputStream(staged)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                digest.update(buf, 0, n);
                total += n;
                if (total > 2L * 1024 * 1024 * 1024) {
                    staged.delete();
                    throw new IOException("Component exceeds the 2 GB staging cap");
                }
            }
        } finally {
            conn.disconnect();
        }
        String actual = hex(digest.digest());
        SupplyChain.Manifest manifest = new SupplyChain.Manifest(fileName, "staged",
                List.of(new SupplyChain.Entry(fileName, expectedSha256, total)));
        SupplyChain.Verification verification = SupplyChain.verify(manifest,
                Map.of(fileName, Files.readAllBytes(staged.toPath())));
        if (!verification.ok() || !actual.equals(expectedSha256)) {
            staged.delete();
            throw new SecurityException(
                    "Component verification failed and the file was deleted. Expected "
                    + expectedSha256 + " but got " + actual + ". Nothing was installed.");
        }
        return new StagedComponent(staged, actual, total);
    }

    /** Move staged file into place, keeping the replaced file for rollback. */
    public static File installStaged(StagedComponent staged, File targetDir, String fileName)
            throws IOException {
        targetDir.mkdirs();
        File target = new File(targetDir, fileName);
        File previous = new File(targetDir, fileName + ".previous");
        if (target.exists()) {
            if (previous.exists()) previous.delete();
            if (!target.renameTo(previous))
                throw new IOException("Could not keep previous component for rollback");
        }
        if (!staged.stagedFile().renameTo(target)) {
            Files.copy(staged.stagedFile().toPath(), target.toPath());
            staged.stagedFile().delete();
        }
        return target;
    }

    public static boolean rollbackComponentFile(File targetDir, String fileName)
            throws IOException {
        File target = new File(targetDir, fileName);
        File previous = new File(targetDir, fileName + ".previous");
        if (!previous.exists()) return false;
        File displaced = new File(targetDir, fileName + ".displaced");
        if (target.exists() && !target.renameTo(displaced))
            throw new IOException("Rollback could not set current file aside");
        if (!previous.renameTo(target)) throw new IOException("Rollback failed");
        if (displaced.exists()) displaced.renameTo(previous);
        return true;
    }

    public static String sha256Hex(byte[] data) {
        return SupplyChain.sha256Hex(data);
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ---- Streaming pairing (own device, PIN/HMAC contract) ----

    /**
     * Pairing attempt against the user's own host: connect, read the host
     * challenge line, answer HMAC-SHA256 keyed by the PIN. The PIN is never
     * stored. A wrong PIN yields no session. Video decode is the named
     * blocker above; this proves reachability + pairing only.
     */
    public static String attemptPairing(StreamingConfig config, String pin) throws IOException {
        if (!StreamingConfig.isValidPairingPin(pin))
            throw new IllegalArgumentException("Pairing PIN must be 4-6 digits");
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(config.address(), config.port()), 5_000);
            socket.setSoTimeout(5_000);
            BufferedReader in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = socket.getOutputStream();
            out.write("DREAMPLAY-PAIR/1\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            String challenge = in.readLine();
            if (challenge == null || !challenge.startsWith("CHALLENGE "))
                throw new IOException("Host did not answer the DreamPlay pairing protocol. "
                        + "Is your streaming host running and paired software installed?");
            String nonce = challenge.substring("CHALLENGE ".length()).trim();
            Mac mac;
            try {
                mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(pin.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            } catch (Exception e) { throw new IllegalStateException(e); }
            String proof = hex(mac.doFinal(nonce.getBytes(StandardCharsets.UTF_8)));
            out.write(("PROOF " + proof + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            String reply = in.readLine();
            if (reply == null) throw new IOException("Host closed the pairing connection");
            if (!reply.startsWith("PAIRED"))
                throw new SecurityException("Pairing refused by host (wrong PIN?): " + reply);
            return reply;
        }
    }

    // ---- WASM plugin manifest ----

    public static WasmPluginPolicy.PluginManifest parsePluginManifest(String jsonText) {
        Map<String, Object> m = JsonMini.parseObject(jsonText);
        Set<WasmPluginPolicy.Capability> caps =
                EnumSet.noneOf(WasmPluginPolicy.Capability.class);
        if (m.get("requestedCapabilities") instanceof List<?> list)
            list.forEach(x -> caps.add(
                    WasmPluginPolicy.Capability.valueOf(String.valueOf(x))));
        List<String> hosts = new ArrayList<>();
        if (m.get("networkHosts") instanceof List<?> list)
            list.forEach(x -> hosts.add(String.valueOf(x)));
        return new WasmPluginPolicy.PluginManifest(
                str(m, "id"), str(m, "name"), str(m, "version"), caps, hosts,
                (int) lng(m, "memoryMb", 16), lng(m, "fuelPerCall", 1_000_000),
                (int) lng(m, "storageKb", 0), (int) lng(m, "runtimeMsPerCall", 1000));
    }

    private static String str(Map<String, Object> m, String key) {
        if (!(m.get(key) instanceof String s))
            throw new IllegalArgumentException("Plugin manifest missing string field " + key);
        return s;
    }

    private static long lng(Map<String, Object> m, String key, long fallback) {
        return m.get(key) instanceof Number n ? n.longValue() : fallback;
    }

    // ---- Keystore-backed secret storage (Steam API key, signing key) ----

    /**
     * Android Keystore-backed secret box. The AES-256 key is generated inside
     * AndroidKeyStore (non-exportable, GCM-only); preferences hold only
     * {@link VaultCrypto} ciphertext bound by AAD to the slot name, so plain
     * preferences never see a secret value and blobs cannot be transplanted
     * between slots. Writes use commit() so a stored token survives process
     * death; a failed commit is an error, never a silent loss.
     */
    public static final class KeystoreBox {
        private static final String ALIAS = "dreamplay-secret-box";
        private final android.content.SharedPreferences prefs;

        public KeystoreBox(Context context) {
            this.prefs = context.getSharedPreferences("dreamplay-secrets", Context.MODE_PRIVATE);
        }

        private SecretKey key() throws Exception {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS))
                return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
            KeyGenerator gen = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build());
            return gen.generateKey();
        }

        public void put(String name, String secret) {
            try {
                String blob = VaultCrypto.seal(key(), name, secret);
                if (!prefs.edit().putString(name, blob).commit())
                    throw new IllegalStateException("Could not persist secret to Keystore box");
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Could not store secret in Keystore", e);
            }
        }

        public String get(String name) {
            String stored = prefs.getString(name, null);
            if (stored == null) return null;
            try {
                if (stored.startsWith("v1."))
                    return VaultCrypto.open(key(), name, stored);
                // Legacy pre-AAD layout ("ivB64:ctB64"): read once, re-seal
                // into the bound format, never write the legacy form again.
                String plain = legacyOpen(stored);
                put(name, plain);
                return plain;
            } catch (Exception e) {
                throw new IllegalStateException("Could not read secret from Keystore", e);
            }
        }

        private String legacyOpen(String stored) throws Exception {
            String[] parts = stored.split(":", 2);
            if (parts.length != 2)
                throw new VaultCrypto.VaultException("Unknown legacy vault format.");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(
                    Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        }

        public boolean has(String name) { return prefs.contains(name); }
        public void remove(String name) {
            if (!prefs.edit().remove(name).commit())
                throw new IllegalStateException("Could not delete secret from Keystore box");
        }
    }

    // ---- Store sign-in (DreamPlay L): system browser, Keystore tokens ----

    /**
     * Token vault backed by {@link KeystoreBox}: each session is ONE
     * AES-GCM blob (see {@link VaultCrypto#encodeSession}) in ONE slot,
     * written atomically. Any authentication failure deletes the slot and
     * reads as signed-out — never as a partial or transplanted session.
     */
    public static final class StoreVault implements StoreAuth.TokenVault {
        private final KeystoreBox box;
        public StoreVault(Context context) { this.box = new KeystoreBox(context); }
        public StoreAuth.Storage storage() {
            return StoreAuth.Storage.ANDROID_KEYSTORE_ENCRYPTED;
        }
        private static String slot(StoreAuth.Store store) {
            return "store-auth-" + store.name().toLowerCase(java.util.Locale.ROOT);
        }
        private static String legacyPrefix(StoreAuth.Store store) {
            return slot(store) + "-";
        }
        public void put(StoreAuth.Session session) {
            box.put(slot(session.store()), VaultCrypto.encodeSession(session));
            deleteLegacyFields(session.store());
        }
        public StoreAuth.Session get(StoreAuth.Store store) {
            try {
                if (box.has(slot(store)))
                    return VaultCrypto.decodeSession(box.get(slot(store)), store);
                // Migrate the old field-per-entry layout once, then remove it.
                String p = legacyPrefix(store);
                if (!box.has(p + "access")) return null;
                StoreAuth.Session migrated = new StoreAuth.Session(store,
                        box.get(p + "account"), box.get(p + "access"),
                        box.get(p + "refresh"),
                        java.time.Instant.ofEpochSecond(
                                Long.parseLong(box.get(p + "expires"))), false);
                put(migrated);
                return migrated;
            } catch (RuntimeException unreadable) {
                delete(store);
                return null;
            }
        }
        public void delete(StoreAuth.Store store) {
            box.remove(slot(store));
            deleteLegacyFields(store);
        }
        private void deleteLegacyFields(StoreAuth.Store store) {
            String p = legacyPrefix(store);
            for (String field : new String[]{"account", "access", "refresh", "expires"})
                if (box.has(p + field)) box.remove(p + field);
        }
        /** Pending PKCE flow material: one Keystore blob, challenge included. */
        public void putPendingPkce(StoreAuth.Pkce pkce) {
            box.put("store-auth-pending", VaultCrypto.encodePkce(pkce));
            clearLegacyPending();
        }
        public StoreAuth.Pkce pendingPkce() {
            try {
                if (!box.has("store-auth-pending")) {
                    // Legacy pending rows lost the challenge; they cannot be
                    // completed safely, so force a fresh sign-in.
                    clearLegacyPending();
                    return null;
                }
                return VaultCrypto.decodePkce(box.get("store-auth-pending"));
            } catch (RuntimeException unreadable) {
                clearPendingPkce();
                return null;
            }
        }
        public void clearPendingPkce() {
            if (box.has("store-auth-pending")) box.remove("store-auth-pending");
            clearLegacyPending();
        }
        private void clearLegacyPending() {
            for (String field : new String[]{"verifier", "state", "nonce", "expires"}) {
                String name = "store-auth-pending-" + field;
                if (box.has(name)) box.remove(name);
            }
        }
    }

    /** Open a store sign-in page in the system browser — never a WebView. */
    public static void openSystemBrowser(Context context, String url) {
        android.net.Uri uri = android.net.Uri.parse(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()))
            throw new SecurityException("Store sign-in pages must be HTTPS.");
        android.content.Intent intent = new android.content.Intent(
                android.content.Intent.ACTION_VIEW, uri);
        intent.addCategory(android.content.Intent.CATEGORY_BROWSABLE);
        context.startActivity(intent);
    }

    private static Map<String, Object> postFormJson(String url,
                                                    Map<String, String> fields)
            throws IOException {
        // formEncode rejects password material before anything is sent.
        byte[] body = StoreAuth.formEncode(fields).getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(15_000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("Accept", "application/json");
        try (OutputStream out = conn.getOutputStream()) { out.write(body); }
        int status = conn.getResponseCode();
        InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
        }
        conn.disconnect();
        if (status < 200 || status >= 300)
            throw new IOException("Store request failed: HTTP " + status);
        if (sb.toString().isBlank()) return Map.of();
        Map<String, Object> parsed = JsonMini.parseObject(sb.toString());
        StoreAuth.rejectPasswordMaterial(parsed);
        return parsed;
    }

    /**
     * Exchange an Epic authorization code (PKCE, no client secret) for a
     * session. The code and verifier are used once and never logged/stored.
     */
    public static StoreAuth.Session exchangeEpicCode(String clientId, String code,
                                                     StoreAuth.Pkce pkce)
            throws IOException {
        StoreAuth.Plan plan = StoreAuth.plan(StoreAuth.Store.EPIC, false, true, true);
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        fields.put("grant_type", "authorization_code");
        fields.put("code", code);
        fields.put("redirect_uri", StoreAuth.redirectUri(StoreAuth.Store.EPIC));
        fields.put("client_id", clientId);
        fields.put("code_verifier", pkce.verifier());
        Map<String, Object> response = postFormJson(plan.tokenEndpoint(), fields);
        Object account = response.get("account_id");
        return StoreAuth.sessionFromTokenResponse(StoreAuth.Store.EPIC,
                account instanceof String s ? s : "", response,
                java.time.Instant.now());
    }

    /** Revoke an Epic token with Epic; local deletion happens regardless. */
    public static void revokeEpicToken(String clientId, String accessToken)
            throws IOException {
        String endpoint = StoreAuth.logoutPlan(StoreAuth.Store.EPIC)
                .revocationEndpoint();
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        fields.put("token", accessToken);
        fields.put("client_id", clientId);
        postFormJson(endpoint, fields);
    }

    /**
     * Verify a Steam OpenID callback with Steam itself
     * (check_authentication), then return the SteamID64. Identity only —
     * no Steam token is issued or stored.
     */
    public static String verifySteamOpenId(android.net.Uri callback)
            throws IOException {
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        for (String name : callback.getQueryParameterNames()) {
            if (name.startsWith("openid."))
                fields.put(name, callback.getQueryParameter(name));
        }
        fields.put("openid.mode", "check_authentication");
        byte[] body = StoreAuth.formEncode(fields).getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(
                "https://steamcommunity.com/openid/login").openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(15_000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream out = conn.getOutputStream()) { out.write(body); }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        conn.disconnect();
        if (!sb.toString().contains("is_valid:true"))
            throw new SecurityException(
                    "Steam did not verify this sign-in. Nothing was stored.");
        return StoreAuth.steamIdFromClaimedId(
                callback.getQueryParameter("openid.claimed_id"));
    }
}
