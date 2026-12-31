package com.dreamscape.dreamplay.core;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * DreamPlay L planted tests: password material, plain storage, token-in-log,
 * state mismatch, implicit flow, expiry and revocation must all be rejected.
 */
public final class StoreAuthTests {
    private StoreAuthTests() {}

    private static int passed;
    private static int failed;

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkThrows(String name, Runnable body) {
        try { body.run(); check(name, false); }
        catch (RuntimeException e) { check(name, true); }
    }

    private static final class FakeVault implements StoreAuth.TokenVault {
        private final StoreAuth.Storage storage;
        private final Map<StoreAuth.Store, StoreAuth.Session> map = new HashMap<>();
        FakeVault(StoreAuth.Storage storage) { this.storage = storage; }
        public StoreAuth.Storage storage() { return storage; }
        public void put(StoreAuth.Session s) { map.put(s.store(), s); }
        public StoreAuth.Session get(StoreAuth.Store store) { return map.get(store); }
        public void delete(StoreAuth.Store store) { map.remove(store); }
    }

    public static int[] run() {
        passed = 0; failed = 0;
        Instant now = Instant.parse("2026-12-30T12:00:00Z");
        SecureRandom random = new SecureRandom(new byte[]{1, 2, 3, 4});

        // Plans: Steam official display, Epic conditional, GOG offline only.
        var steam = StoreAuth.plan(StoreAuth.Store.STEAM, false, false, false);
        check("L steam official sign-in offered", steam.official() && steam.signInOffered());
        check("L steam openid url is steamcommunity https",
                StoreAuth.steamOpenIdUrl().startsWith(
                        "https://steamcommunity.com/openid/login?"));
        check("L steam openid return is dreamplay scheme",
                StoreAuth.steamOpenIdUrl().contains("dreamplay%3A%2F%2Fauth%2Fsteam"));
        var gog = StoreAuth.plan(StoreAuth.Store.GOG, false, true, true);
        check("L gog never offers sign-in",
                !gog.signInOffered()
                        && gog.method() == StoreAuth.Method.OFFLINE_IMPORT_NO_ACCOUNT);
        check("L epic kill switch blocks sign-in",
                !StoreAuth.plan(StoreAuth.Store.EPIC, true, true, true).signInOffered());
        check("L epic needs acknowledgement",
                !StoreAuth.plan(StoreAuth.Store.EPIC, false, false, true).signInOffered());
        check("L epic needs registered client (no impersonation)",
                !StoreAuth.plan(StoreAuth.Store.EPIC, false, true, false).signInOffered());
        var epic = StoreAuth.plan(StoreAuth.Store.EPIC, false, true, true);
        check("L epic offered only with ack+client+kill off, unofficial flagged",
                epic.signInOffered() && !epic.official()
                        && epic.warning().equals(StorePolicy.EPIC_WARNING));

        // Planted: password grant / password material always rejected.
        checkThrows("L planted password grant rejected",
                () -> StoreAuth.requireMethodAllowed(StoreAuth.Method.PASSWORD_GRANT));
        checkThrows("L planted password in payload rejected",
                () -> StoreAuth.rejectPasswordMaterial(
                        Map.of("access_token", "x", "password", "hunter2")));
        checkThrows("L planted client_secret rejected",
                () -> StoreAuth.rejectPasswordMaterial(Map.of("client_secret", "s")));
        checkThrows("L planted token response with password rejected",
                () -> StoreAuth.sessionFromTokenResponse(StoreAuth.Store.EPIC, "u",
                        Map.of("access_token", "t", "expires_in", 3600,
                                "password", "hunter2"), now));

        // Planted: token in plain storage / log / clipboard rejected.
        for (StoreAuth.Storage bad : new StoreAuth.Storage[]{
                StoreAuth.Storage.PLAIN_PREFERENCES, StoreAuth.Storage.PLAIN_FILE,
                StoreAuth.Storage.LOG, StoreAuth.Storage.CLIPBOARD}) {
            checkThrows("L planted token storage rejected " + bad,
                    () -> StoreAuth.requireKeystoreOnly(bad));
        }
        var session = StoreAuth.sessionFromTokenResponse(StoreAuth.Store.EPIC, "user1",
                Map.of("access_token", "SECRET-TOKEN-VALUE", "refresh_token", "REFRESH-VALUE",
                        "expires_in", 3600), now);
        checkThrows("L planted save to plain vault rejected",
                () -> StoreAuth.saveSession(
                        new FakeVault(StoreAuth.Storage.PLAIN_PREFERENCES), session));
        FakeVault vault = new FakeVault(StoreAuth.Storage.ANDROID_KEYSTORE_ENCRYPTED);
        StoreAuth.saveSession(vault, session);
        check("L session saved to keystore vault", vault.get(StoreAuth.Store.EPIC) == session);
        check("L session toString redacts token",
                !session.toString().contains("SECRET-TOKEN-VALUE")
                        && !session.toString().contains("REFRESH-VALUE"));
        check("L logSafe carries no token",
                !StoreAuth.logSafe(StoreAuth.Store.EPIC, "signed-in", session.expiresAt())
                        .contains("SECRET"));
        check("L looksLikeSecret flags token text",
                StoreAuth.looksLikeSecret("access_token=abc")
                        && StoreAuth.looksLikeSecret("Authorization: Bearer abc")
                        && !StoreAuth.looksLikeSecret("signed in to Epic"));

        // OAuth PKCE URL shape.
        StoreAuth.Pkce pkce = StoreAuth.newPkce(random, now);
        String url = StoreAuth.authorizationUrl(epic, "registered-client-id", pkce);
        check("L epic auth url https + pkce s256 + state",
                url.startsWith("https://www.epicgames.com/id/authorize?")
                        && url.contains("code_challenge_method=S256")
                        && url.contains("state=" + pkce.state())
                        && url.contains("response_type=code"));
        check("L epic auth url has no secret/password",
                !url.contains("client_secret") && !url.contains("password"));
        check("L pkce toString redacted", !pkce.toString().contains(pkce.verifier()));
        checkThrows("L epic auth url without client id rejected",
                () -> StoreAuth.authorizationUrl(epic, " ", pkce));
        checkThrows("L auth url for gog rejected",
                () -> StoreAuth.authorizationUrl(gog, "x", pkce));

        // Callback validation: good code passes; planted variants fail.
        String good = "dreamplay://auth/epic?code=authcode123&state=" + pkce.state();
        check("L callback accepts matching state",
                StoreAuth.parseCallback(StoreAuth.Store.EPIC, good, pkce, now)
                        .code().equals("authcode123"));
        check("L callback toString redacts code",
                !StoreAuth.parseCallback(StoreAuth.Store.EPIC, good, pkce, now)
                        .toString().contains("authcode123"));
        checkThrows("L planted callback state mismatch rejected",
                () -> StoreAuth.parseCallback(StoreAuth.Store.EPIC,
                        "dreamplay://auth/epic?code=x&state=wrong", pkce, now));
        checkThrows("L planted callback wrong scheme rejected",
                () -> StoreAuth.parseCallback(StoreAuth.Store.EPIC,
                        "https://evil.example/auth/epic?code=x&state=" + pkce.state(),
                        pkce, now));
        checkThrows("L planted implicit token fragment rejected",
                () -> StoreAuth.parseCallback(StoreAuth.Store.EPIC,
                        "dreamplay://auth/epic?state=" + pkce.state()
                                + "#access_token=leaked", pkce, now));
        checkThrows("L planted token in callback query rejected",
                () -> StoreAuth.parseCallback(StoreAuth.Store.EPIC,
                        "dreamplay://auth/epic?access_token=leaked&state=" + pkce.state(),
                        pkce, now));
        checkThrows("L planted password in callback rejected",
                () -> StoreAuth.parseCallback(StoreAuth.Store.EPIC,
                        "dreamplay://auth/epic?code=x&password=hunter2&state="
                                + pkce.state(), pkce, now));
        checkThrows("L planted expired flow rejected",
                () -> StoreAuth.parseCallback(StoreAuth.Store.EPIC, good, pkce,
                        now.plusSeconds(StoreAuth.FLOW_TTL_SECONDS + 1)));
        checkThrows("L planted error callback rejected",
                () -> StoreAuth.parseCallback(StoreAuth.Store.EPIC,
                        "dreamplay://auth/epic?error=access_denied&state=" + pkce.state(),
                        pkce, now));

        // Steam identity shaping.
        check("L steam id extracted",
                StoreAuth.steamIdFromClaimedId(
                        "https://steamcommunity.com/openid/id/76561198000000000")
                        .equals("76561198000000000"));
        checkThrows("L planted foreign claimed id rejected",
                () -> StoreAuth.steamIdFromClaimedId(
                        "https://evil.example/openid/id/76561198000000000"));

        // Device code: validation + polling decisions.
        var device = StoreAuth.validateDeviceCode("ABCD-EFGH",
                "https://example.com/device", 5, 600, now);
        check("L device poll pending waits",
                StoreAuth.devicePollDecision("authorization_pending", device, now, 5)
                        .equals("wait 5s"));
        check("L device poll slow_down backs off",
                StoreAuth.devicePollDecision("slow_down", device, now, 5)
                        .equals("wait 10s"));
        check("L device poll denied stops",
                StoreAuth.devicePollDecision("access_denied", device, now, 5)
                        .contains("stop"));
        check("L device poll expired",
                StoreAuth.devicePollDecision("authorization_pending", device,
                        now.plusSeconds(601), 5).contains("expired"));
        checkThrows("L planted device code http verification rejected",
                () -> StoreAuth.validateDeviceCode("ABCD",
                        "http://example.com/device", 5, 600, now));

        // Expiry / revocation / kill switch make sessions unusable.
        check("L fresh session usable", session.usable(now, false));
        check("L expired session unusable",
                !session.usable(now.plusSeconds(7200), false));
        check("L epic kill switch makes session unusable",
                !session.usable(now, true));
        var revoked = session.markRevoked();
        check("L revoked session unusable and tokenless",
                !revoked.usable(now, false) && revoked.accessToken().isEmpty());
        checkThrows("L planted revoked session never stored",
                () -> StoreAuth.saveSession(vault, revoked));
        checkThrows("L planted implausible token expiry rejected",
                () -> StoreAuth.sessionFromTokenResponse(StoreAuth.Store.EPIC, "u",
                        Map.of("access_token", "t", "expires_in", 999999999), now));
        checkThrows("L planted gog session rejected",
                () -> new StoreAuth.Session(StoreAuth.Store.GOG, "u", "t", "",
                        now.plusSeconds(60), false));

        // Logout deletes locally and names revocation.
        var logout = StoreAuth.logout(vault, StoreAuth.Store.EPIC);
        check("L logout deletes local token", vault.get(StoreAuth.Store.EPIC) == null);
        check("L epic logout names revocation endpoint",
                logout.revocationEndpoint().contains("/revoke"));
        check("L steam logout explains no token issued",
                StoreAuth.logoutPlan(StoreAuth.Store.STEAM).userFacingSummary()
                        .contains("no token"));
        check("L gog logout is a no-op explanation",
                StoreAuth.logoutPlan(StoreAuth.Store.GOG).userFacingSummary()
                        .contains("never connected"));

        return new int[]{passed, failed};
    }
}
