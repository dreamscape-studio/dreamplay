package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * Planted tests for the pinned manifest key + Keystore vault core.
 * The real private keys never enter the repo, so these prove the negative
 * space: attacker-signed, unknown-key, transplanted, tampered, and
 * wrong-slot material must all be refused. Positive verification against
 * the actual pinned keys is proven publisher-side at signing time.
 */
public final class ManifestKeystoreTests {
    private ManifestKeystoreTests() {}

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

    public static int[] run() throws Exception {
        passed = 0; failed = 0;

        // Pinned key: fingerprint constant must match the pinned SPKI bytes,
        // so editing one without the other fails here, not in production.
        byte[] spki = Base64.getDecoder().decode(ManifestKeys.PUBLIC_KEY_SPKI_B64);
        String fp = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(spki));
        check("pinned Ed25519 fingerprint matches SPKI", fp.equals(ManifestKeys.SPKI_SHA256));
        check("pinned key parses as Ed25519",
                ManifestKeys.publicKey().getAlgorithm().matches("Ed25519|EdDSA"));
        check("trusted keys contain exactly the pinned keyId",
                ManifestKeys.trustedKeys().keySet().equals(java.util.Set.of(ManifestKeys.KEY_ID)));

        // Attacker signs a valid profile and claims the pinned keyId: refused.
        CompatProfile profile = CompatProfile.fromPreset("planted", "Planted",
                Preset.DINO_STORM);
        KeyPair attacker = SignedProfile.generateKeyPair();
        SignedProfile.Envelope forged = SignedProfile.sign(
                profile, ManifestKeys.KEY_ID, attacker.getPrivate());
        checkThrows("attacker-signed profile claiming pinned keyId refused",
                () -> ManifestKeys.verifyProfile(forged));
        SignedProfile.Envelope unknown = SignedProfile.sign(
                profile, "attacker-key", attacker.getPrivate());
        checkThrows("unknown keyId refused before parse",
                () -> ManifestKeys.verifyProfile(unknown));

        // Supply-chain digest: blank/garbage/attacker signatures never verify.
        SupplyChain.Manifest manifest = new SupplyChain.Manifest("dxvk", "1.0",
                List.of(new SupplyChain.Entry("lib/dxvk.so",
                        SupplyChain.sha256Hex("x".getBytes(StandardCharsets.UTF_8)), 1)));
        check("blank supply-chain signature refused",
                !ManifestKeys.verifySupplyChainDigest(manifest, ""));
        check("garbage supply-chain signature refused",
                !ManifestKeys.verifySupplyChainDigest(manifest, "!!!not-base64!!!"));
        java.security.Signature sig = java.security.Signature.getInstance("Ed25519");
        sig.initSign(attacker.getPrivate());
        sig.update(ManifestKeys.supplyChainSigningBytes(manifest));
        String attackerSig = Base64.getEncoder().encodeToString(sig.sign());
        check("attacker supply-chain signature refused",
                !ManifestKeys.verifySupplyChainDigest(manifest, attackerSig));

        // Vault crypto: roundtrip, then every planted misuse must throw.
        KeyGenerator gen = KeyGenerator.getInstance("AES");
        gen.init(256);
        SecretKey key = gen.generateKey();
        SecretKey otherKey = gen.generateKey();
        String blob = VaultCrypto.seal(key, "store-auth-epic", "token-value");
        check("vault seal/open roundtrip",
                VaultCrypto.open(key, "store-auth-epic", blob).equals("token-value"));
        check("vault blob is versioned ciphertext, no plaintext",
                blob.startsWith("v1.") && !blob.contains("token-value"));
        check("fresh IV per seal (same plaintext, different blob)",
                !VaultCrypto.seal(key, "store-auth-epic", "token-value").equals(blob));
        checkThrows("transplanted blob (wrong slot AAD) refused",
                () -> VaultCrypto.open(key, "store-auth-steam", blob));
        checkThrows("wrong key refused",
                () -> VaultCrypto.open(otherKey, "store-auth-epic", blob));
        String tampered = blob.substring(0, blob.length() - 2)
                + (blob.endsWith("A") ? "B" : "A") + blob.charAt(blob.length() - 1);
        checkThrows("tampered ciphertext refused",
                () -> VaultCrypto.open(key, "store-auth-epic", tampered));
        checkThrows("unknown vault version refused",
                () -> VaultCrypto.open(key, "store-auth-epic", "v9." + blob.substring(3)));
        checkThrows("legacy unbound blob refused by core (migration is Android-side)",
                () -> VaultCrypto.open(key, "store-auth-epic", "aXY=:Y3Q="));

        // Session codec: delimiter-hostile fields survive; misuse refused.
        StoreAuth.Session session = new StoreAuth.Session(StoreAuth.Store.EPIC,
                "acct:1\n2", "access:token\nwith:seps", "refresh",
                Instant.ofEpochSecond(1_900_000_000L), false);
        StoreAuth.Session decoded = VaultCrypto.decodeSession(
                VaultCrypto.encodeSession(session), StoreAuth.Store.EPIC);
        check("session codec roundtrip with hostile delimiters",
                decoded.accountId().equals(session.accountId())
                        && decoded.accessToken().equals(session.accessToken())
                        && decoded.expiresAt().equals(session.expiresAt()));
        checkThrows("session store mismatch refused",
                () -> VaultCrypto.decodeSession(
                        VaultCrypto.encodeSession(session), StoreAuth.Store.STEAM));
        checkThrows("revoked session never encoded",
                () -> VaultCrypto.encodeSession(session.markRevoked()));
        checkThrows("trailing bytes in session payload refused",
                () -> VaultCrypto.decodeSession(
                        VaultCrypto.encodeSession(session) + "x", StoreAuth.Store.EPIC));

        // PKCE codec: challenge preserved (legacy layout dropped it).
        StoreAuth.Pkce pkce = StoreAuth.newPkce(
                new java.security.SecureRandom(), Instant.now());
        StoreAuth.Pkce pkceDecoded = VaultCrypto.decodePkce(VaultCrypto.encodePkce(pkce));
        check("pkce codec preserves verifier+challenge+state",
                pkceDecoded.verifier().equals(pkce.verifier())
                        && pkceDecoded.challenge().equals(pkce.challenge())
                        && pkceDecoded.state().equals(pkce.state()));

        return new int[]{passed, failed};
    }
}
