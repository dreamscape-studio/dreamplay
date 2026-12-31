package com.dreamscape.dreamplay.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Supply-chain manifest verification (SHA-256). A component bundle ships a
 * manifest of path → hash + size; nothing from the bundle is installed
 * unless every entry verifies and nothing extra is present. Comparison is
 * constant-time. The canonical manifest digest is what gets signed
 * (see {@link SignedProfile} for the Ed25519 pattern).
 *
 * <p>X2 fix (lane-fuzz M01/M05): the v1 canonical form joined fields with
 * spaces/newlines, so a path embedding {@code " <hash> <size>\n<next>"}
 * digested identically to a different, multi-entry manifest — a signed
 * digest could be transplanted onto a forged manifest. The v2 form is
 * length-prefixed binary (see {@link Manifest#canonicalDigest()}), which
 * is unambiguous for every field value. Digest values therefore change
 * for all manifests: previously signed digests must be re-signed, and v1
 * digests must not be accepted as a fallback (that would keep the forgery).
 * Manifest name/version additionally reject control/bidi characters (M05);
 * paths keep accepting spaces/newlines because the encoding, not a
 * character ban, is what makes them safe here.
 */
public final class SupplyChain {
    private SupplyChain() {}

    private static final Pattern SHA256_PATTERN = Pattern.compile("[0-9a-f]{64}");

    public record Entry(String path, String sha256, long sizeBytes) {
        public Entry {
            validatePath(path);
            if (sha256 == null || !SHA256_PATTERN.matcher(sha256).matches())
                throw new IllegalArgumentException(
                        "sha256 must be 64 lowercase hex chars for " + path);
            if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be >= 0");
        }
    }

    static void validatePath(String path) {
        if (path == null || path.isBlank() || path.length() > 512)
            throw new IllegalArgumentException("Manifest path must be 1..512 chars");
        String normalized = path.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:/.*"))
            throw new IllegalArgumentException("Manifest path must be relative: " + path);
        for (String segment : normalized.split("/"))
            if (segment.isEmpty() || segment.equals(".") || segment.equals(".."))
                throw new IllegalArgumentException(
                        "Manifest path must not contain empty/./.. segments: " + path);
    }

    /** Control chars and bidi overrides: display/log injection in identifiers. */
    private static boolean hasControlOrBidi(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7f || (c >= 0x202a && c <= 0x202e)
                    || (c >= 0x2066 && c <= 0x2069) || c == 0x200e || c == 0x200f)
                return true;
        }
        return false;
    }

    public record Manifest(String name, String version, List<Entry> entries) {
        public Manifest {
            if (name == null || name.isBlank() || name.length() > 80
                    || hasControlOrBidi(name))
                throw new IllegalArgumentException(
                        "Manifest name must be 1..80 chars, no control/bidi chars");
            if (version == null || version.isBlank() || version.length() > 32
                    || hasControlOrBidi(version))
                throw new IllegalArgumentException(
                        "Manifest version must be 1..32 chars, no control/bidi chars");
            Objects.requireNonNull(entries, "entries");
            if (entries.isEmpty())
                throw new IllegalArgumentException("Manifest needs at least one entry");
            Set<String> seen = new HashSet<>();
            for (Entry e : entries)
                if (!seen.add(e.path()))
                    throw new IllegalArgumentException("Duplicate manifest path: " + e.path());
            entries = List.copyOf(entries);
        }

        /**
         * Digest over the canonical v2 form (entries sorted by path), so
         * the signature does not depend on serialization order.
         *
         * <p>Encoding, all integers big-endian: the domain separator
         * {@code "dreamplay-supplychain-manifest-v2\0"}, then
         * length-prefixed UTF-8 name and version, a 4-byte entry count,
         * and per entry length-prefixed UTF-8 path, length-prefixed
         * SHA-256 hex, and the 8-byte size. Length prefixes are byte
         * lengths. No field value — including one containing spaces,
         * newlines, or a whole fake entry line — can shift a field
         * boundary, so distinct manifests cannot share a canonical form.
         */
        public String canonicalDigest() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] domain = "dreamplay-supplychain-manifest-v2\0"
                    .getBytes(StandardCharsets.UTF_8);
            out.write(domain, 0, domain.length);
            writeLengthPrefixed(out, name);
            writeLengthPrefixed(out, version);
            writeInt(out, entries.size());
            entries.stream().sorted(Comparator.comparing(Entry::path)).forEach(e -> {
                writeLengthPrefixed(out, e.path());
                writeLengthPrefixed(out, e.sha256());
                writeLong(out, e.sizeBytes());
            });
            return sha256Hex(out.toByteArray());
        }

        private static void writeLengthPrefixed(ByteArrayOutputStream out, String value) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            writeInt(out, bytes.length);
            out.write(bytes, 0, bytes.length);
        }

        private static void writeInt(ByteArrayOutputStream out, int value) {
            out.write(value >>> 24);
            out.write(value >>> 16);
            out.write(value >>> 8);
            out.write(value);
        }

        private static void writeLong(ByteArrayOutputStream out, long value) {
            for (int shift = 56; shift >= 0; shift -= 8)
                out.write((int) (value >>> shift));
        }
    }

    public enum ProblemKind { MISSING, EXTRA, HASH_MISMATCH, SIZE_MISMATCH }

    public record Problem(ProblemKind kind, String path, String detail) {}

    public record Verification(boolean ok, List<Problem> problems) {
        public Verification { problems = List.copyOf(problems); }
    }

    public static String sha256Hex(byte[] data) {
        Objects.requireNonNull(data, "data");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable on this JVM", e);
        }
    }

    /**
     * Verify actual file contents against the manifest. Extra files are a
     * problem too: an unlisted file in a component bundle is exactly how a
     * tampered bundle hides. All problems are reported, not just the first.
     */
    public static Verification verify(Manifest manifest, Map<String, byte[]> actualFiles) {
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(actualFiles, "actualFiles");
        List<Problem> problems = new ArrayList<>();
        Map<String, Entry> expected = new HashMap<>();
        manifest.entries().forEach(e -> expected.put(e.path(), e));
        for (Entry e : manifest.entries()) {
            byte[] actual = actualFiles.get(e.path());
            if (actual == null) {
                problems.add(new Problem(ProblemKind.MISSING, e.path(),
                        "Listed in manifest but not present."));
                continue;
            }
            if (actual.length != e.sizeBytes())
                problems.add(new Problem(ProblemKind.SIZE_MISMATCH, e.path(),
                        "Expected " + e.sizeBytes() + " bytes, got " + actual.length + "."));
            String actualHash = sha256Hex(actual);
            if (!MessageDigest.isEqual(
                    actualHash.getBytes(StandardCharsets.UTF_8),
                    e.sha256().getBytes(StandardCharsets.UTF_8)))
                problems.add(new Problem(ProblemKind.HASH_MISMATCH, e.path(),
                        "SHA-256 does not match the manifest."));
        }
        for (String path : actualFiles.keySet())
            if (!expected.containsKey(path))
                problems.add(new Problem(ProblemKind.EXTRA, path,
                        "Present but not listed in the manifest."));
        return new Verification(problems.isEmpty(), problems);
    }

    /** Throws unless verification passes; use before installing anything. */
    public static void requireVerified(Manifest manifest, Map<String, byte[]> actualFiles) {
        Verification v = verify(manifest, actualFiles);
        if (!v.ok())
            throw new SecurityException("Supply-chain verification failed for "
                    + manifest.name() + " " + manifest.version() + ": "
                    + v.problems().size() + " problem(s), first: "
                    + v.problems().get(0).kind() + " " + v.problems().get(0).path());
    }
}
