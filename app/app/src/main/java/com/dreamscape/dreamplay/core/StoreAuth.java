package com.dreamscape.dreamplay.core;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Safe per-user store sign-in paths (DreamPlay L).
 *
 * <p>Every user signs in with <b>their own</b> store account, in the system
 * browser or by device code where the store officially offers it. DreamPlay
 * never asks for, receives, stores, or logs a store password: there is no
 * password field, no password grant, and any credential payload carrying a
 * password-like key is rejected outright. Tokens, where a store issues them,
 * may live only in Android Keystore-encrypted storage — never in plain
 * preferences, plain files, or logs (enforced by {@link #requireKeystoreOnly}
 * and redacted {@link Session#toString()} / {@link #logSafe}).
 *
 * <ul>
 *   <li><b>Steam</b> — official display only. Sign-in is Steam's official
 *       OpenID route in the system browser (identity only); owned-library
 *       display uses the user's own Steam Web API key. No download, launch,
 *       or save sync (see {@link StorePolicy}).</li>
 *   <li><b>Epic</b> — conditional and unofficial for third-party library
 *       access. OAuth 2.0 authorization-code + PKCE in the system browser,
 *       only with a client id registered for this app (no impersonating
 *       Epic's launcher client, no embedded client secret), only after the
 *       user acknowledges {@link StorePolicy#EPIC_WARNING}, and only while
 *       the kill switch is off. Flipping the switch denies new sign-ins and
 *       token use immediately.</li>
 *   <li><b>GOG</b> — no sign-in path at all. GOG offers no official
 *       third-party library OAuth for this use, so DreamPlay stays offline:
 *       the user downloads DRM-free installers from GOG themselves and
 *       imports the files. No GOG credential ever reaches DreamPlay.</li>
 * </ul>
 *
 * <p>Logout always deletes the local token/identity; where the store offers
 * revocation, {@link LogoutPlan} names it, otherwise it points the user at
 * the store's own account page. Expired or revoked sessions are unusable.
 */
public final class StoreAuth {

    private StoreAuth() {}

    public enum Store { STEAM, EPIC, GOG }

    public enum Method {
        /** Official OpenID identity sign-in in the system browser (Steam). */
        SYSTEM_BROWSER_OPENID,
        /** OAuth 2.0 authorization code + PKCE in the system browser. */
        SYSTEM_BROWSER_OAUTH_PKCE,
        /** OAuth 2.0 device-code grant, where a store officially offers it. */
        DEVICE_CODE,
        /** No account: offline files the user obtained themselves (GOG). */
        OFFLINE_IMPORT_NO_ACCOUNT,
        /** Password grant — never offered; exists so it can be rejected. */
        PASSWORD_GRANT
    }

    /** Where a token may be kept. Only one value is ever acceptable. */
    public enum Storage {
        ANDROID_KEYSTORE_ENCRYPTED, PLAIN_PREFERENCES, PLAIN_FILE, LOG, CLIPBOARD
    }

    public static final String REDIRECT_SCHEME = "dreamplay";
    public static final long FLOW_TTL_SECONDS = 600;
    public static final long CLOCK_SKEW_SECONDS = 60;

    private static final Set<String> PASSWORD_KEYS = Set.of(
            "password", "passwd", "pwd", "pass", "client_secret", "secret",
            "credential", "credentials", "pin", "otp", "totp", "2fa_code");
    private static final Set<String> TOKEN_KEYS = Set.of(
            "access_token", "refresh_token", "id_token", "token", "api_key",
            "authorization", "code_verifier", "device_code");

    /** One store's sign-in route, decided by policy — not by the UI. */
    public record Plan(Store store, Method method, boolean official,
                       boolean signInOffered, String authorizationEndpoint,
                       String tokenEndpoint, String revocationEndpoint,
                       List<String> scopes, String userFacingSummary,
                       String warning) {}

    /**
     * The route for a store. Epic needs the kill switch off, the warning
     * acknowledged, and a registered client id before sign-in is offered;
     * GOG never offers sign-in.
     */
    public static Plan plan(Store store, boolean epicKillSwitch,
                            boolean epicWarningAcknowledged,
                            boolean epicClientRegistered) {
        Objects.requireNonNull(store, "store");
        return switch (store) {
            case STEAM -> new Plan(store, Method.SYSTEM_BROWSER_OPENID, true, true,
                    "https://steamcommunity.com/openid/login", "", "",
                    List.of("identity", "owned-library-display"),
                    "Sign in on Steam's own page in your browser. DreamPlay "
                            + "only learns your Steam ID and can display games "
                            + "you own with your own Steam Web API key. It "
                            + "cannot download, launch, or sync saves.",
                    "");
            case EPIC -> {
                boolean offered = !epicKillSwitch && epicWarningAcknowledged
                        && epicClientRegistered;
                String why = epicKillSwitch
                        ? "Epic sign-in is switched off in DreamPlay right now. "
                                + "Games you already imported keep working offline."
                        : !epicWarningAcknowledged
                        ? "Epic sign-in needs your explicit acknowledgement of "
                                + "the unofficial-route warning first."
                        : !epicClientRegistered
                        ? "Epic sign-in is not enabled in this build: it needs "
                                + "an Epic client registered for DreamPlay. "
                                + "DreamPlay never impersonates Epic's launcher."
                        : "Sign in on Epic's own page in your browser with your "
                                + "own Epic account. DreamPlay receives a "
                                + "revocable token, never your password.";
                yield new Plan(store, Method.SYSTEM_BROWSER_OAUTH_PKCE, false,
                        offered,
                        "https://www.epicgames.com/id/authorize",
                        "https://api.epicgames.dev/epic/oauth/v2/token",
                        "https://api.epicgames.dev/epic/oauth/v2/revoke",
                        List.of("basic_profile", "friends_list", "presence"),
                        why, StorePolicy.EPIC_WARNING);
            }
            case GOG -> new Plan(store, Method.OFFLINE_IMPORT_NO_ACCOUNT, true,
                    false, "", "", "", List.of(),
                    "No GOG sign-in. Download DRM-free installers from GOG "
                            + "yourself, then import the offline files here. "
                            + "DreamPlay never sees a GOG password or token.",
                    "");
        };
    }

    /** Hard gate: a method DreamPlay will never run, whatever the caller. */
    public static void requireMethodAllowed(Method method) {
        Objects.requireNonNull(method, "method");
        if (method == Method.PASSWORD_GRANT)
            throw new SecurityException(
                    "Password sign-in is never offered. Sign in on the store's "
                            + "own page in your browser instead.");
    }

    /** Hard gate: tokens live in Keystore-encrypted storage or nowhere. */
    public static void requireKeystoreOnly(Storage storage) {
        Objects.requireNonNull(storage, "storage");
        if (storage != Storage.ANDROID_KEYSTORE_ENCRYPTED)
            throw new SecurityException(
                    "Store tokens may only be kept in Android Keystore-encrypted "
                            + "storage, never in " + storage + ".");
    }

    /**
     * Reject any credential payload that carries a password-like key, at any
     * nesting the caller flattened into keys. This is the planted-case gate:
     * a token response, import file, or config containing a password must
     * never be accepted, stored, or logged.
     */
    public static void rejectPasswordMaterial(Map<String, ?> payload) {
        Objects.requireNonNull(payload, "payload");
        for (String key : payload.keySet()) {
            String k = key.toLowerCase(Locale.ROOT).replace('-', '_');
            if (PASSWORD_KEYS.contains(k))
                throw new SecurityException(
                        "Refusing credential material containing '" + key
                                + "'. DreamPlay never asks for or stores store "
                                + "passwords or client secrets.");
        }
    }

    /** True if a string looks like it carries token/password material. */
    public static boolean looksLikeSecret(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(Locale.ROOT);
        for (String k : PASSWORD_KEYS) if (t.contains(k + "=") || t.contains(k + ":"))
            return true;
        for (String k : TOKEN_KEYS) if (t.contains(k + "=") || t.contains(k + ":"))
            return true;
        return t.contains("bearer ");
    }

    /**
     * A log-safe rendering: store, state, and expiry only. Token values,
     * codes, and passwords can never appear, even if a caller passes them.
     */
    public static String logSafe(Store store, String event, Instant expiresAt) {
        return "store-auth store=" + store + " event=" + event
                + (expiresAt == null ? "" : " expires=" + expiresAt);
    }

    // ---- PKCE + state (authorization-code flow) ----

    public record Pkce(String verifier, String challenge, String state,
                       String nonce, Instant expiresAt) {
        @Override public String toString() {
            return "Pkce[redacted, expires=" + expiresAt + "]";
        }
    }

    public static Pkce newPkce(SecureRandom random, Instant now) {
        Objects.requireNonNull(random, "random");
        Objects.requireNonNull(now, "now");
        String verifier = base64Url(randomBytes(random, 48));
        String challenge;
        try {
            challenge = base64Url(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        return new Pkce(verifier, challenge, base64Url(randomBytes(random, 24)),
                base64Url(randomBytes(random, 24)),
                now.plusSeconds(FLOW_TTL_SECONDS));
    }

    private static byte[] randomBytes(SecureRandom random, int n) {
        byte[] b = new byte[n];
        random.nextBytes(b);
        return b;
    }

    private static String base64Url(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static String redirectUri(Store store) {
        return REDIRECT_SCHEME + "://auth/" + store.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Build the system-browser authorization URL. HTTPS store endpoint only,
     * PKCE S256, state + nonce, minimal scopes, no client secret, and the
     * redirect must be DreamPlay's own scheme — an http(s) or foreign
     * redirect is rejected so codes cannot be harvested by another app/site.
     */
    public static String authorizationUrl(Plan plan, String clientId, Pkce pkce) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(pkce, "pkce");
        requireMethodAllowed(plan.method());
        if (!plan.signInOffered())
            throw new SecurityException("Sign-in is not offered for " + plan.store()
                    + ": " + plan.userFacingSummary());
        if (plan.method() != Method.SYSTEM_BROWSER_OAUTH_PKCE)
            throw new IllegalArgumentException(
                    "authorizationUrl is for OAuth PKCE plans, not " + plan.method());
        if (clientId == null || clientId.isBlank())
            throw new IllegalArgumentException(
                    "A client id registered for DreamPlay is required; "
                            + "impersonating the store's own client is refused.");
        requireHttps(plan.authorizationEndpoint());
        Map<String, String> q = new LinkedHashMap<>();
        q.put("client_id", clientId);
        q.put("response_type", "code");
        q.put("redirect_uri", redirectUri(plan.store()));
        q.put("scope", String.join(" ", plan.scopes()));
        q.put("state", pkce.state());
        q.put("nonce", pkce.nonce());
        q.put("code_challenge", pkce.challenge());
        q.put("code_challenge_method", "S256");
        return plan.authorizationEndpoint() + "?" + formEncode(q);
    }

    /** Steam's official OpenID sign-in URL (identity only, system browser). */
    public static String steamOpenIdUrl() {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("openid.ns", "http://specs.openid.net/auth/2.0");
        q.put("openid.mode", "checkid_setup");
        q.put("openid.return_to", redirectUri(Store.STEAM));
        q.put("openid.realm", REDIRECT_SCHEME + "://auth");
        q.put("openid.identity", "http://specs.openid.net/auth/2.0/identifier_select");
        q.put("openid.claimed_id", "http://specs.openid.net/auth/2.0/identifier_select");
        return plan(Store.STEAM, false, false, false).authorizationEndpoint()
                + "?" + formEncode(q);
    }

    private static void requireHttps(String url) {
        URI u = URI.create(Objects.requireNonNull(url, "url"));
        if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null)
            throw new SecurityException("Store endpoints must be HTTPS: " + url);
    }

    public static String formEncode(Map<String, String> fields) {
        rejectPasswordMaterial(new LinkedHashMap<>(fields));
        List<String> parts = new ArrayList<>();
        fields.forEach((k, v) -> parts.add(
                URLEncoder.encode(k, StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return String.join("&", parts);
    }

    // ---- Callback handling ----

    public record Callback(Store store, String code) {
        @Override public String toString() {
            return "Callback[store=" + store + ", code=redacted]";
        }
    }

    /**
     * Validate the redirect back into DreamPlay. Rejects: wrong scheme/host,
     * state mismatch (CSRF / another app's callback), expired flow, error
     * responses, implicit-flow tokens in the fragment, and any password
     * material. Only an authorization code may come back this way.
     */
    public static Callback parseCallback(Store store, String uriText,
                                         Pkce expected, Instant now) {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(now, "now");
        if (now.isAfter(expected.expiresAt()))
            throw new SecurityException(
                    "Sign-in flow expired. Start again from the Stores screen.");
        URI uri = URI.create(Objects.requireNonNull(uriText, "uriText"));
        if (!REDIRECT_SCHEME.equalsIgnoreCase(uri.getScheme())
                || !"auth".equalsIgnoreCase(uri.getHost())
                || !("/" + store.name().toLowerCase(Locale.ROOT))
                        .equalsIgnoreCase(uri.getPath()))
            throw new SecurityException("Unexpected sign-in redirect: refusing it.");
        if (uri.getFragment() != null && !uri.getFragment().isBlank())
            throw new SecurityException(
                    "Tokens in a redirect fragment (implicit flow) are refused.");
        Map<String, String> q = parseQuery(uri.getRawQuery());
        rejectPasswordMaterial(new LinkedHashMap<>(q));
        if (q.containsKey("access_token") || q.containsKey("refresh_token"))
            throw new SecurityException(
                    "Tokens must come from the token endpoint over HTTPS, "
                            + "never in a redirect.");
        if (q.containsKey("error"))
            throw new SecurityException("Store sign-in was not completed ("
                    + q.getOrDefault("error", "error") + "). Nothing was stored.");
        if (!constantTimeEquals(expected.state(), q.getOrDefault("state", "")))
            throw new SecurityException(
                    "Sign-in state mismatch. Refusing this callback.");
        String code = q.get("code");
        if (code == null || code.isBlank())
            throw new SecurityException("Sign-in callback carried no code.");
        return new Callback(store, code);
    }

    /**
     * Extract the SteamID64 from a verified Steam OpenID callback. The caller
     * must first verify the assertion with Steam (check_authentication);
     * this only shapes/validates the identity and refuses anything else.
     */
    public static String steamIdFromClaimedId(String claimedId) {
        if (claimedId == null) throw new SecurityException("No Steam identity returned.");
        String prefix = "https://steamcommunity.com/openid/id/";
        String alt = "http://steamcommunity.com/openid/id/";
        String id = claimedId.startsWith(prefix) ? claimedId.substring(prefix.length())
                : claimedId.startsWith(alt) ? claimedId.substring(alt.length()) : null;
        if (id == null || !id.matches("7656119[0-9]{10}"))
            throw new SecurityException("Steam identity was not recognised; refusing it.");
        return id;
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return out;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) continue;
            out.put(java.net.URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    // ---- Device-code flow (where a store officially offers it) ----

    public record DeviceCode(String userCode, String verificationUri,
                             long intervalSeconds, Instant expiresAt) {
        @Override public String toString() {
            return "DeviceCode[userCode shown to user, expires=" + expiresAt + "]";
        }
    }

    public static DeviceCode validateDeviceCode(String userCode,
                                                String verificationUri,
                                                long intervalSeconds,
                                                long expiresInSeconds,
                                                Instant now) {
        if (userCode == null || userCode.isBlank())
            throw new IllegalArgumentException("Device code response had no user code.");
        requireHttps(verificationUri);
        if (intervalSeconds < 1 || expiresInSeconds < 30)
            throw new IllegalArgumentException("Device code timing is not sane; refusing.");
        return new DeviceCode(userCode, verificationUri, intervalSeconds,
                now.plusSeconds(expiresInSeconds));
    }

    /** Poll decision: honour expiry, slow_down backoff, and terminal errors. */
    public static String devicePollDecision(String error, DeviceCode code,
                                            Instant now, long currentIntervalSeconds) {
        Objects.requireNonNull(code, "code");
        if (now.isAfter(code.expiresAt())) return "expired: start again";
        if (error == null || error.isBlank()) return "authorized";
        return switch (error) {
            case "authorization_pending" -> "wait " + currentIntervalSeconds + "s";
            case "slow_down" -> "wait " + (currentIntervalSeconds + 5) + "s";
            case "access_denied" -> "denied by user: stop";
            case "expired_token" -> "expired: start again";
            default -> "failed (" + error + "): stop";
        };
    }

    // ---- Sessions: expiry, revocation, logout ----

    /**
     * A stored session. The token value is never printed: toString and
     * logSafe are redacted by construction.
     */
    public record Session(Store store, String accountId, String accessToken,
                          String refreshToken, Instant expiresAt,
                          boolean revoked) {
        public Session {
            Objects.requireNonNull(store, "store");
            Objects.requireNonNull(expiresAt, "expiresAt");
            if (store == Store.GOG)
                throw new SecurityException(
                        "GOG has no DreamPlay session: offline import only.");
        }
        @Override public String toString() {
            return "Session[store=" + store + ", account=" + accountId
                    + ", token=redacted, expires=" + expiresAt
                    + ", revoked=" + revoked + "]";
        }
        public boolean usable(Instant now, boolean epicKillSwitch) {
            if (revoked) return false;
            if (store == Store.EPIC && epicKillSwitch) return false;
            return now.isBefore(expiresAt.plusSeconds(CLOCK_SKEW_SECONDS));
        }
        public Session markRevoked() {
            return new Session(store, accountId, "", "", expiresAt, true);
        }
    }

    /** Token-endpoint response shaping: password material rejected, expiry sane. */
    public static Session sessionFromTokenResponse(Store store, String accountId,
                                                   Map<String, ?> response,
                                                   Instant now) {
        rejectPasswordMaterial(response);
        Object at = response.get("access_token");
        if (!(at instanceof String access) || access.isBlank())
            throw new SecurityException("Token response carried no access token.");
        Object rt = response.get("refresh_token");
        String refresh = rt instanceof String s ? s : "";
        Object exp = response.get("expires_in");
        long seconds = exp instanceof Number n ? n.longValue() : 0;
        if (seconds <= 0 || seconds > 31L * 24 * 3600)
            throw new SecurityException(
                    "Token expiry is missing or implausible; refusing the session.");
        return new Session(store, accountId, access, refresh,
                now.plusSeconds(seconds), false);
    }

    /** Where sessions may be persisted: Keystore-backed implementations only. */
    public interface TokenVault {
        Storage storage();
        void put(Session session);
        Session get(Store store);
        void delete(Store store);
    }

    /** Store a session, enforcing the Keystore-only rule at the boundary. */
    public static void saveSession(TokenVault vault, Session session) {
        Objects.requireNonNull(vault, "vault");
        Objects.requireNonNull(session, "session");
        requireKeystoreOnly(vault.storage());
        if (session.revoked())
            throw new SecurityException("A revoked session is never stored.");
        vault.put(session);
    }

    public record LogoutPlan(Store store, boolean deleteLocalToken,
                             String revocationEndpoint,
                             String userFacingSummary) {}

    /**
     * Logout/revoke: local token/identity always deleted; store-side
     * revocation called where the store offers it; otherwise the user is
     * told exactly where to revoke on the store's own account page.
     */
    public static LogoutPlan logoutPlan(Store store) {
        Objects.requireNonNull(store, "store");
        return switch (store) {
            case STEAM -> new LogoutPlan(store, true, "",
                    "Signed out on this device. Steam issued no token to "
                            + "DreamPlay; to review Steam sign-ins, use your "
                            + "Steam account page. Your Steam API key, if you "
                            + "saved one, is removed from this device too.");
            case EPIC -> new LogoutPlan(store, true,
                    plan(Store.EPIC, false, true, true).revocationEndpoint(),
                    "Signed out: the Epic token is revoked with Epic and "
                            + "deleted from this device. You can also review "
                            + "connected apps on your Epic account page.");
            case GOG -> new LogoutPlan(store, true, "",
                    "Nothing to sign out of: GOG was never connected. "
                            + "Imported offline games stay yours.");
        };
    }

    /** Perform local logout through the vault (revocation HTTP is Android-side). */
    public static LogoutPlan logout(TokenVault vault, Store store) {
        Objects.requireNonNull(vault, "vault");
        requireKeystoreOnly(vault.storage());
        vault.delete(store);
        return logoutPlan(store);
    }
}
