package com.dreamscape.dreamplay.diag;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Signed file-tree manifests (Ed25519): prove an installed component/game
 * tree is exactly what was signed — nothing missing, extra, or tampered.
 * Core {@code SignedProfile} signs one profile; this signs whole trees
 * (Wine/Box64/DXVK components, game installs) for GameDoctor and Rollback.
 *
 * <p>Verify-before-trust: {@link #verifyTree} checks the signature first and
 * refuses to diff against an unsigned/forged manifest. Manifest parsing is
 * strict — absolute paths, {@code ..}, backslashes, duplicates and malformed
 * hashes are rejected, so a crafted manifest cannot point outside the tree.
 * Symlinks inside a tree are rejected, never followed.
 */
public final class SignedFiles {
    private SignedFiles() {}

    private static final String DOMAIN = "DREAMPLAY-SIGNED-FILES-V1\n";
    static final int MAX_FILES = 100_000;

    public record Entry(String relPath, long size, String sha256) {
        public Entry { validateRelPath(relPath); }
    }

    public record Manifest(String label, long createdEpochSec, List<Entry> entries) {
        public Manifest {
            if (label == null || label.contains("\n") || label.contains("\t"))
                throw new IllegalArgumentException("bad label");
            entries = entries.stream()
                    .sorted(Comparator.comparing(Entry::relPath)).toList();
            for (int i = 1; i < entries.size(); i++)
                if (entries.get(i).relPath().equals(entries.get(i - 1).relPath()))
                    throw new IllegalArgumentException("duplicate entry: " + entries.get(i).relPath());
        }
        /** Canonical bytes that get signed. Order-independent by construction. */
        byte[] canonical() {
            StringBuilder sb = new StringBuilder(DOMAIN);
            sb.append(label).append('\n').append(createdEpochSec).append('\n');
            for (Entry e : entries)
                sb.append(e.relPath()).append('\t').append(e.size())
                  .append('\t').append(e.sha256()).append('\n');
            return sb.toString().getBytes(StandardCharsets.UTF_8);
        }
        public String serialize() {
            return new String(canonical(), StandardCharsets.UTF_8);
        }
        /** Strict parse of {@link #serialize()} output. */
        public static Manifest parse(String text) {
            if (text == null || !text.startsWith(DOMAIN))
                throw new IllegalArgumentException("not a signed-files manifest");
            String[] lines = text.substring(DOMAIN.length()).split("\n", -1);
            if (lines.length < 2) throw new IllegalArgumentException("truncated manifest");
            String label = lines[0];
            long created;
            try { created = Long.parseLong(lines[1]); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("bad timestamp"); }
            List<Entry> entries = new ArrayList<>();
            for (int i = 2; i < lines.length; i++) {
                if (lines[i].isEmpty()) {
                    if (i == lines.length - 1) break;
                    throw new IllegalArgumentException("blank line in manifest");
                }
                String[] f = lines[i].split("\t", -1);
                if (f.length != 3) throw new IllegalArgumentException("bad entry line: " + lines[i]);
                long size;
                try { size = Long.parseLong(f[1]); }
                catch (NumberFormatException e) { throw new IllegalArgumentException("bad size"); }
                if (size < 0) throw new IllegalArgumentException("negative size");
                if (!f[2].matches("[0-9a-f]{64}"))
                    throw new IllegalArgumentException("bad sha256 for " + f[0]);
                entries.add(new Entry(f[0], size, f[2])); // validates the path
            }
            if (entries.size() > MAX_FILES)
                throw new IllegalArgumentException("too many files: " + entries.size());
            return new Manifest(label, created, entries);
        }
    }

    public record SignedManifest(Manifest manifest, String signatureB64) {}

    public record TreeReport(boolean signatureValid, List<String> missing,
                             List<String> extra, List<String> tampered) {
        public TreeReport {
            missing = List.copyOf(missing);
            extra = List.copyOf(extra);
            tampered = List.copyOf(tampered);
        }
        public boolean ok() {
            return signatureValid && missing.isEmpty() && extra.isEmpty() && tampered.isEmpty();
        }
    }

    public static KeyPair newKeyPair() {
        try { return KeyPairGenerator.getInstance("Ed25519").generateKeyPair(); }
        catch (Exception e) { throw new IllegalStateException("Ed25519 unavailable", e); }
    }

    public static SignedManifest sign(Manifest manifest, PrivateKey key) {
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(key);
            s.update(manifest.canonical());
            return new SignedManifest(manifest,
                    Base64.getEncoder().encodeToString(s.sign()));
        } catch (Exception e) { throw new IllegalStateException("signing failed", e); }
    }

    public static boolean verifySignature(SignedManifest signed, PublicKey key) {
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key);
            s.update(signed.manifest().canonical());
            return s.verify(Base64.getDecoder().decode(signed.signatureB64()));
        } catch (Exception e) {
            return false; // malformed signature/key is a failed verification
        }
    }

    /** Hash every regular file under {@code root}. Symlinks are rejected. */
    public static Manifest scan(Path root, String label) throws IOException {
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted().toList()) {
                if (p.equals(root)) continue;
                if (Files.isSymbolicLink(p))
                    throw new IOException("symlink in tree, refusing: " + root.relativize(p));
                if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
                String rel = root.relativize(p).toString().replace('\\', '/');
                entries.add(new Entry(rel, Files.size(p), sha256(p)));
                if (entries.size() > MAX_FILES)
                    throw new IOException("too many files under " + root);
            }
        }
        return new Manifest(label, System.currentTimeMillis() / 1000, entries);
    }

    /**
     * Diff a tree against a signed manifest. A bad signature yields
     * {@code signatureValid=false} and empty diffs — never trust the list.
     */
    public static TreeReport verifyTree(Path root, SignedManifest signed, PublicKey key)
            throws IOException {
        if (!verifySignature(signed, key))
            return new TreeReport(false, List.of(), List.of(), List.of());
        return diff(root, signed.manifest());
    }

    /** Diff against an already-trusted (e.g. locally created) manifest. */
    public static TreeReport diff(Path root, Manifest expected) throws IOException {
        Map<String, Entry> want = new LinkedHashMap<>();
        for (Entry e : expected.entries()) want.put(e.relPath(), e);
        Manifest actual = scan(root, expected.label());
        Map<String, Entry> have = new LinkedHashMap<>();
        for (Entry e : actual.entries()) have.put(e.relPath(), e);

        List<String> missing = new ArrayList<>(), extra = new ArrayList<>(),
                tampered = new ArrayList<>();
        for (Entry e : expected.entries()) {
            Entry a = have.get(e.relPath());
            if (a == null) missing.add(e.relPath());
            else if (a.size() != e.size()
                    || !MessageDigest.isEqual(a.sha256().getBytes(StandardCharsets.UTF_8),
                                              e.sha256().getBytes(StandardCharsets.UTF_8)))
                tampered.add(e.relPath());
        }
        for (String rel : have.keySet()) if (!want.containsKey(rel)) extra.add(rel);
        return new TreeReport(true, missing, extra, tampered);
    }

    static void validateRelPath(String rel) {
        if (rel == null || rel.isBlank() || rel.startsWith("/") || rel.contains("\\")
                || rel.contains("\n") || rel.contains("\t"))
            throw new IllegalArgumentException("bad relative path: " + rel);
        for (String part : rel.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals(".."))
                throw new IllegalArgumentException("bad relative path: " + rel);
    }

    static String sha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }
}
