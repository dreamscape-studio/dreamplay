#!/usr/bin/env python3
"""Q169 staging draft + Q173 fixes (Q171 N1/N2) + Q179 E-B/P-B (Q177)
+ Q181 hardening (Q178 R4-R8) + Q188 contract amendment (Q187 option a)
+ Q192 provenance-union amendment (Q191 option 1)
+ Q193 tightening (Q190 R1/R2), merged Q195
+ Q194 review fixes F1/F2 (F3 already in Q195 via R2), Q197
+ Q199 option A canonical-lowercase source_repo, Q200,
+ Q204 single-pin merge (Q200 doc/helpers + Q201 split shape)
+ Q207 fold of Q205 hyphen-edge owner rule into that shape:
duplicate-path enforcement.

Closes Q166 gap D2 / Q162 gap G: JSON Schema (even Q166's fixed schema
with uniqueItems) cannot express "unique by path", so a same-path /
different-hash record pair passes schema-only validation, and a naive
dict-by-path loader silently keeps the last record. This stdlib-only
module is the checker-side check the Q166 schema description demands:
the generator/loader MUST reject duplicate `path` values itself.

Fail-closed contract:
  * empty manifest rejected unless the caller explicitly opts in with
    keyword-only allow_empty=True (Q177 E-B, Q178 R4: non-bool values
    such as "false"/1/None raise TypeError, never truthiness opt-in;
    load_records_file/the CLI have no allow_empty passthrough and
    never opt in)
  * duplicate `path` (any hash/bytes/status, incl. exact duplicate)
  * paths colliding after NFC+casefold normalization (Q177 P-B, key
    NFC(casefold(NFC(path))) so it is idempotent, Q178 R5): the pair
    is rejected naming both paths and the first occurrence; original
    paths are never rewritten and a single uppercase/non-NFC path
    still passes. There is NO allowlist mechanism (Q178 R6): a real
    case/NFD-distinct upstream pair is resolved only by an explicit
    code change here, which is the decision record. Paths already
    failing the segment rules do not enter the normalized check, so
    invalid paths get no spurious collision error (Q178 R5(c))
  * duplicate `archive!member` key (parsed tuple, member records)
  * path segment violations mirroring Q166 rules: no empty segment
    (leading/trailing slash, `//`), no `.`/`..` segment, no backslash,
    no control characters (U+0000-U+001F, U+007F), no stray `!`;
    member records: exactly one `!`, archive basename not dot-led and
    ending `.tzst`/`.tar.zst`, member relative and non-empty.
  * malformed records: not a list of objects, missing/extra fields,
    bytes not int >= 1 (bool rejected), sha256 not lowercase 64-hex,
    status outside the amended enum (Q162 enum + `icon-b64`, Q188),
    provenance malformed (Q188, below).

Q188 amendment (Q187 option a, draft -- NOT landed, NOT reviewed):
the pinned snapshot manifest (204 records) carries exactly 6 fields
per record, so the exact field set is now {bytes, path, sha256,
status, source_repo, source_commit} and `icon-b64` joins the status
enum (15 launcher-icon PNG records). Provenance is format-checked,
fail closed: source_repo must fullmatch
https://github.com/<owner>/<repo> (no trailing slash, .git suffix in
any letter case, query, or dot-only owner/repo segment -- Q193/Q190
R1: the Q188 regex accepted all of `winlator.git`, owner `..`, repo
`.` despite this text) and source_commit must be lowercase 40-hex
(git SHA-1). Q193/Q190 R2 is schema-side only (the `$` end anchor
accepted a trailing newline under re.search); this module already
fullmatches, so no module change was needed for R2. Dot-led but
non-dot-only segments (e.g. repo `.github`) and `.git` not at the
end (e.g. `my.git.repo`) still pass: only the second-identity
spellings are rejected. Both formats
are measured from the pinned manifest only (2 repos, 204/204 40-hex);
a future non-GitHub host or SHA-256 commit fails here until an
explicit code change -- that change is the decision record (R6
style, no allowlist). Consequence: Q162 4-field member records now
FAIL this contract (6 field-set errors) until the generator emits
provenance for member records; do not project fields away to hide
that (Q187 option b rejected). `icon-b64` is enum-only: it is not
coupled to icon/PNG paths in this draft (reviewer decision).

Q192 union amendment (Q191 option 1, draft -- NOT landed, NOT
reviewed): provenance is a flat discriminated union by exact field
set. A record is base {bytes, path, sha256, status} plus EXACTLY ONE
provenance branch, never both, neither, or a partial branch:
  * GitHub branch (Q188, unchanged): {source_repo, source_commit},
    exact 6 fields -- the 204 pinned plain records and the rebuilt
    libGL member keep their Q188 shape byte-for-byte.
  * Distro deb branch (Q192): {deb_package, deb_version, deb_sha256,
    deb_pool_path}, exact 8 fields -- for members whose shipped bytes
    are a distro build (Q191: 5 rootfs members are Ubuntu 24.04
    noble arm64 .deb builds; assigning them an upstream GitHub commit
    would be fabrication). A nested `provenance` object was rejected
    for this draft: it would churn all 204 existing records and every
    consumer for no added checking power. Reviewer may still prefer
    it; that is a shape decision, not a safety one.
Deb formats are measured from Q191/MANIFEST.tsv only, fail closed,
fullmatch only: package is a Debian binary-package name; version is
[epoch:]upstream[-revision] starting with a digit; deb_sha256 is
lowercase 64-hex and must differ from the member sha256 (the .deb
file bytes are never the member file bytes); deb_pool_path is
pool/main/<prefix>/<source>/<package>_<version>_arm64.deb with the
basename cross-checked against deb_package/deb_version. Component
`main` and arch `arm64` are pinned from the measured records (R6
style): a universe/multiverse package or another arch FAILS until an
explicit code change, which is the decision record. The source
directory cannot be derived from the binary package name (libblkid1
comes from source util-linux), so it is pattern-checked only.
Q194 F1 (Q197): the deb branch is member-path only -- a deb record
whose path lacks exactly one `!` FAILS (zero measured plain deb
records; the schema was already member-scoped, so module and schema
scope now agree for deb). The GitHub branch stays plain+member (204
measured plain). A future measured plain deb record amends this
deliberately. Deb is NOT pinned to rootfs.tzst and deb_package is
NOT coupled to the member soname (Q194: mapping not derivable in
general; SBOM/MANIFEST is the source of truth).
Q194 F2 (Q197): the pool prefix IS derivable from the source
directory (Debian pool rule: source starting `lib` -> first 4
chars, else first char; measured 5/5: libglvnd->libg, libidn2->libi,
util-linux->u, p11-kit->p) and is cross-checked beside the basename
check. The source directory itself stays pattern-only (arbitrary
source with a rule-consistent prefix passes; MANIFEST cross-check
is the catcher). JSON Schema cannot express either cross-check, so
the loader MUST (this module does).
Q194 F3 was already satisfied by Q195 (R2 guard extended to every
deb/GitHub/sha schema pattern: `(?![\\s\\S])`, never bare `$`); Q197
regression-verifies it, no pattern change.
Q199 option A (Q200, merged Q204): source_repo owner/repo segments are pinned
canonical lowercase `[a-z0-9_.-]+` in module and schema (identical
core), closing the case-variant second-identity spelling
(`BRUNODEV85/GLADIO`) Q196 left open. Measured data is already
all-lowercase (204 pinned + 1 union GitHub record), so 0 records
break. The validator/schema reject uppercase and never silently
rewrite; lowercasing happens only at emission via
canonical_source_repo() below, which generator_emission.py must
IMPORT (never redefine) when emitting from pin sources.
SBOM/manifest joins compare exact strings via the imported
source_repos_match_exact (sbom_join.py): a case-variant entry fails
loud, never a silent casefold rescue. Display-case fidelity, if
ever wanted, belongs in a separate display field, not this
provenance identity field.
Q205 hyphen-edge owner tightening (folded in Q207, Q202 note 3):
the owner segment additionally rejects a leading hyphen, a
trailing hyphen, and consecutive hyphens (`-a`, `a-`, `a--b` --
not valid GitHub usernames), via lookaheads in the identical
module/schema core -- still ONE pin, in this module only.
Owner-only and minimal: single internal hyphens pass (`a-b`),
the repo segment is unchanged (repo hyphen edges still pass),
and dot/underscore owners still pass -- this is not full GitHub
username validation. canonical_source_repo() raises on a
hyphen-edge owner (defence-in-depth re-check, so the generator
importing it fails closed too); the join predicate is False
for one even when both sides are equal.
Residuals, deliberate: format is not truth -- swapping whole deb
provenance between two members, or a wrong-but-well-formed GitHub
commit, passes here; only generator-from-MANIFEST emission plus
SBOM/manifest cross-check catches that.

Plain (non-member) records get the same segment rules without the
archive-suffix requirement, so one call can validate a whole manifest.

Residuals (Q178 R7, same class, not checked): homoglyph/confusable
paths, Windows reserved names, trailing dot/space, colon/ADS
(`libx.so:stream`), `<>:"|?*`, and 8.3 short-name collisions. The
P-B justification rests on the SBOM review/spoofing hazard, which
stands alone; closing the residuals needs an ASCII-only rule plus a
real manifest census.

NOT landed: staging reference only. Landing = call validate_records()
from load_binary_manifest (checker loader) and from the snapshot
manifest generator before writing, under batched approval.
Device NOT TESTED.
"""
import json
import re
import sys
import unicodedata

STATUSES = ("same-upstream", "diff-upstream", "new", "icon-b64")
_BASE_FIELDS = {"bytes", "path", "sha256", "status"}
_GITHUB_FIELDS = _BASE_FIELDS | {"source_repo", "source_commit"}
_DEB_FIELDS = _BASE_FIELDS | {"deb_package", "deb_version",
                             "deb_sha256", "deb_pool_path"}
# Q171 N1: always fullmatch -- `$` would accept a trailing newline.
_SHA256_RE = re.compile(r"[0-9a-f]{64}")
_CONTROL_RE = re.compile(r"[\x00-\x1f\x7f]")
# Q188: GitHub provenance formats, fullmatch only (see docstring).
# Q193 (Q190 R1): owner/repo must not be dot-only (`(?!\.+/` for the
# owner, `(?!\.+(?![\s\S]))` for the repo at end-of-string) and the
# repo must not end in a `.git` suffix in any letter case
# (`(?![...]*\.[gG][iI][tT](?![\s\S]))`), so one repo cannot carry
# two provenance identities. Lookaheads only, no lookbehind, so the
# identical core pattern works in the JSON Schema copy (ECMA regex),
# which wraps it as ^<core>(?![\s\S]) -- Q190 R2 end guard, replacing
# `$`, which under re.search accepted a trailing newline. Q195 merge:
# R2 guard also applied to every Q192 deb-branch schema pattern.
# Q204 SINGLE PIN (Q200/Q199 option A): this _SOURCE_REPO_RE is the
# ONLY canonical-lowercase pin definition in the merged packet.
# generator_emission.py / sbom_join.py import the helpers below and
# must never copy this pattern; single_pin_audit.py gates that.
# Owner/repo segment classes lowercase-only
# [a-z0-9_.-]+; the .git lookahead is kept byte-identical (now
# partly redundant: .GIT fails via the segment class), minimal diff.
# Q207/Q205: owner hyphen edges rejected by lookaheads only (no
# lookbehind, ECMA-safe): (?!-) leading, (?![...]*--) consecutive
# (class excludes `/`, so it cannot reach into the repo segment),
# (?![...]*-/) trailing. Repo segment untouched. The lookahead
# classes use `*`, so the pin still has exactly two `[a-z0-9_.-]+`
# segment classes -- single_pin_audit.py counts that and also
# requires this lookahead sequence exactly once.
_SOURCE_REPO_RE = re.compile(
    r"https://github\.com/(?!\.+/)(?!-)"
    r"(?![a-z0-9_.-]*--)(?![a-z0-9_.-]*-/)[a-z0-9_.-]+/"
    r"(?!\.+(?![\s\S]))"
    r"(?![A-Za-z0-9_.-]*\.[gG][iI][tT](?![\s\S]))"
    r"[a-z0-9_.-]+")
_SOURCE_COMMIT_RE = re.compile(r"[0-9a-f]{40}")
# Q192: distro deb provenance formats, fullmatch only (see docstring).
_DEB_PACKAGE_RE = re.compile(r"[a-z0-9][a-z0-9+.-]+")
_DEB_VERSION_RE = re.compile(
    r"(?:[0-9]+:)?[0-9][A-Za-z0-9.+~]*(?:-[A-Za-z0-9.+~]+)?")
_DEB_POOL_PATH_RE = re.compile(
    r"pool/main/[a-z0-9][a-z0-9+.-]*/[a-z0-9][a-z0-9+.-]*/"
    r"[a-z0-9][a-z0-9+.-]*_[0-9][A-Za-z0-9.+~-]*_arm64\.deb")

_SEGMENT_RE = re.compile(r"[A-Za-z0-9_.-]+")


def canonical_source_repo(owner, repo):
    """Emission-side canonical form (Q204 single pin; Q200 helper).

    The generator calls this when emitting source_repo from a pin
    source: ASCII owner/repo are lowercased, so stored identity has
    exactly one spelling. This is the ONLY place case is rewritten;
    validate_records/schema reject uppercase outright. Non-ASCII,
    dot-only, empty, slash/space-bearing or .git-suffixed segments
    raise ValueError (never mangled); non-str raises TypeError.
    Q207/Q205: a hyphen-edge owner (-a / a- / a--b, any case)
    also raises, via the defence-in-depth _SOURCE_REPO_RE
    re-check -- the single pin, no second copy of the rule.
    """
    if not isinstance(owner, str) or not isinstance(repo, str):
        raise TypeError("owner/repo must be str")
    for seg in (owner, repo):
        if not seg.isascii() or not _SEGMENT_RE.fullmatch(seg) \
                or not seg.strip("."):
            raise ValueError(f"bad source_repo segment {seg!r}")
    if repo.lower().endswith(".git"):
        raise ValueError(f"bad source_repo segment {repo!r}")
    url = f"https://github.com/{owner.lower()}/{repo.lower()}"
    if not _SOURCE_REPO_RE.fullmatch(url):  # defence in depth
        raise ValueError(f"non-canonical source_repo {url!r}")
    return url


def source_repos_match_exact(a, b):
    """SBOM/manifest join predicate (Q204 single pin; Q200 helper).

    True iff both are the same canonical-lowercase source_repo.
    A case-variant (or otherwise non-canonical, incl. Q207/Q205
    hyphen-edge owner) entry is False -- fails loud at the join,
    never a silent casefold rescue.
    """
    return isinstance(a, str) and a == b \
        and _SOURCE_REPO_RE.fullmatch(a) is not None


def _normalized_key(path):
    """Idempotent collision key: NFC(casefold(NFC(path))) (Q178 R5).

    Plain NFC(path).casefold() is not NFC-stable where casefold
    decomposes (e.g. U+01F0 -> j + U+030C); the outer NFC makes
    key(key(p)) == key(p). Original paths are never rewritten.
    """
    return unicodedata.normalize(
        "NFC", unicodedata.normalize("NFC", path).casefold())


class EnforcementError(ValueError):
    """Raised with every violation found (never a silent last-wins)."""

    def __init__(self, errors):
        self.errors = list(errors)
        super().__init__("; ".join(self.errors))


def _segment_errors(label, value):
    """Q166 segment rule for one slash-separated relative path part."""
    errors = []
    if not isinstance(value, str) or value == "":
        return [f"{label}: empty or not a string: {value!r}"]
    if "\\" in value:
        errors.append(f"{label}: backslash forbidden: {value!r}")
    if _CONTROL_RE.search(value):
        errors.append(f"{label}: control character forbidden: {value!r}")
    for seg in value.split("/"):
        if seg == "":
            errors.append(f"{label}: empty segment (leading/trailing "
                          f"slash or '//'): {value!r}")
        elif seg in (".", ".."):
            errors.append(f"{label}: dot segment {seg!r} forbidden: "
                          f"{value!r}")
        elif "!" in seg:
            errors.append(f"{label}: stray '!' in segment {seg!r}: "
                          f"{value!r}")
    return errors


def _path_errors(path):
    """Segment rules for a full record path (plain or archive!member)."""
    if not isinstance(path, str) or path == "":
        return [f"path: empty or not a string: {path!r}"]
    if path.count("!") > 1:
        return [f"path: more than one '!': {path!r}"]
    if "!" not in path:
        return _segment_errors("path", path)
    archive, member = path.split("!", 1)
    errors = _segment_errors("archive", archive)
    errors += _segment_errors("member", member)
    basename = archive.rsplit("/", 1)[-1]
    if basename.startswith("."):
        errors.append(f"archive: basename must not start with '.': "
                      f"{archive!r}")
    if not (basename.endswith(".tzst") or basename.endswith(".tar.zst")) \
            or basename in (".tzst", ".tar.zst"):
        errors.append(f"archive: basename must end .tzst/.tar.zst with "
                      f"a non-empty stem: {archive!r}")
    return errors


def validate_records(records, *, allow_empty=False):
    """Return {path: record} or raise EnforcementError (fail closed).

    An empty manifest is rejected unless allow_empty=True is passed
    explicitly as a keyword (Q177 E-B, Q178 R4): a vacuous pass over
    zero records is a fail-open, and a real binary manifest is never
    legitimately empty. A non-bool allow_empty is API misuse and
    raises TypeError before any record is examined, so a truthy
    string like "false" can never opt in by accident.
    """
    if type(allow_empty) is not bool:
        raise TypeError(
            f"allow_empty must be bool, got "
            f"{type(allow_empty).__name__}: {allow_empty!r}")
    if not isinstance(records, list):
        raise EnforcementError(
            [f"records: expected a list, got {type(records).__name__}"])
    if not records and allow_empty is not True:
        raise EnforcementError(
            ["records: empty manifest (allow_empty not set)"])
    errors = []
    by_path = {}
    by_normalized = {}
    member_keys = {}
    for i, rec in enumerate(records):
        where = f"record[{i}]"
        if not isinstance(rec, dict):
            errors.append(f"{where}: not an object: {rec!r}")
            continue
        # Q192: exact field set must be exactly one provenance branch
        # (GitHub exact-6 XOR deb exact-8); both/neither/partial fail.
        if set(rec) == _GITHUB_FIELDS:
            branch = "github"
        elif set(rec) == _DEB_FIELDS:
            branch = "deb"
        else:
            errors.append(f"{where}: fields {sorted(rec)} != "
                          f"{sorted(_GITHUB_FIELDS)} (github branch) "
                          f"nor {sorted(_DEB_FIELDS)} (deb branch)")
            continue
        path, sha, size, status = (rec["path"], rec["sha256"],
                                   rec["bytes"], rec["status"])
        path_errors = _path_errors(path)
        errors += [f"{where}: {e}" for e in path_errors]
        if not isinstance(sha, str) or not _SHA256_RE.fullmatch(sha):
            errors.append(f"{where}: sha256 not lowercase 64-hex: {sha!r}")
        if isinstance(size, bool) or not isinstance(size, int) or size < 1:
            errors.append(f"{where}: bytes not an integer >= 1: {size!r}")
        if status not in STATUSES:
            errors.append(f"{where}: status not in {STATUSES}: {status!r}")
        if branch == "github":
            source_repo, source_commit = (rec["source_repo"],
                                          rec["source_commit"])
            if not isinstance(source_repo, str) or \
                    not _SOURCE_REPO_RE.fullmatch(source_repo):
                errors.append(f"{where}: source_repo not "
                              f"https://github.com/<owner>/<repo>: "
                              f"{source_repo!r}")
            if not isinstance(source_commit, str) or \
                    not _SOURCE_COMMIT_RE.fullmatch(source_commit):
                errors.append(f"{where}: source_commit not lowercase "
                              f"40-hex: {source_commit!r}")
        else:
            # Q194 F1 (Q197): deb branch is member-path only. Zero
            # measured plain deb records; schema already requires
            # archive!member, so accepting plain here diverged.
            if isinstance(path, str) and path.count("!") != 1:
                errors.append(f"{where}: deb branch requires an "
                              f"archive!member path (exactly one "
                              f"'!'): {path!r}")
            deb_package = rec["deb_package"]
            deb_version = rec["deb_version"]
            deb_sha256 = rec["deb_sha256"]
            deb_pool_path = rec["deb_pool_path"]
            package_ok = isinstance(deb_package, str) and \
                _DEB_PACKAGE_RE.fullmatch(deb_package)
            if not package_ok:
                errors.append(f"{where}: deb_package not a Debian "
                              f"binary-package name: {deb_package!r}")
            version_ok = isinstance(deb_version, str) and \
                _DEB_VERSION_RE.fullmatch(deb_version)
            if not version_ok:
                errors.append(f"{where}: deb_version not "
                              f"[epoch:]upstream[-revision]: "
                              f"{deb_version!r}")
            if not isinstance(deb_sha256, str) or \
                    not _SHA256_RE.fullmatch(deb_sha256):
                errors.append(f"{where}: deb_sha256 not lowercase "
                              f"64-hex: {deb_sha256!r}")
            elif deb_sha256 == sha:
                errors.append(f"{where}: deb_sha256 equals member "
                              f"sha256 (deb file bytes are never the "
                              f"member bytes): {deb_sha256!r}")
            if not isinstance(deb_pool_path, str) or \
                    not _DEB_POOL_PATH_RE.fullmatch(deb_pool_path):
                errors.append(f"{where}: deb_pool_path not "
                              f"pool/main/<prefix>/<source>/"
                              f"<package>_<version>_arm64.deb: "
                              f"{deb_pool_path!r}")
            else:
                # Q194 F2 (Q197): pool prefix is derived from the
                # source directory (Debian pool rule), not free
                # text: lib* source -> first 4 chars, else first
                # char. Source dir itself stays pattern-only.
                _parts = deb_pool_path.split("/")
                _prefix, _source = _parts[2], _parts[3]
                _expected_prefix = (_source[:4]
                                    if _source.startswith("lib")
                                    else _source[:1])
                if _prefix != _expected_prefix:
                    errors.append(f"{where}: deb_pool_path prefix "
                                  f"{_prefix!r} != "
                                  f"{_expected_prefix!r} derived "
                                  f"from source {_source!r}: "
                                  f"{deb_pool_path!r}")
                if package_ok and version_ok:
                    # Cross-field: pool basename is derived, not
                    # free text (epoch, if any, is not part of
                    # the filename).
                    file_version = deb_version.split(":", 1)[-1]
                    expected = (f"{deb_package}_{file_version}"
                                f"_arm64.deb")
                    if deb_pool_path.rsplit("/", 1)[-1] != expected:
                        errors.append(f"{where}: deb_pool_path "
                                      f"basename != {expected!r}: "
                                      f"{deb_pool_path!r}")
        if isinstance(path, str):
            if path in by_path:
                prev = by_path[path]
                kind = ("exact duplicate" if prev == rec else
                        "same path, different record "
                        f"(sha256 {str(prev['sha256'])[:12]}… vs "
                        f"{str(sha)[:12]}…)")
                errors.append(f"{where}: duplicate path ({kind}): {path!r}")
            else:
                by_path[path] = rec
                # Q177 P-B: reject NFC+casefold collisions (last-wins
                # on case/normalization-insensitive filesystems);
                # exact duplicates above keep their original message
                # and get no normalization error (Q178 R5(b)). Paths
                # already failing segment rules are not registered,
                # so invalid paths add no spurious collision (R5(c)).
                # by_normalized stores the first occurrence only and
                # is never overwritten, so a triple names record[0]
                # for both later collisions (R5(a)).
                if not path_errors:
                    norm_key = _normalized_key(path)
                    if norm_key in by_normalized:
                        j, prev_path = by_normalized[norm_key]
                        errors.append(
                            f"{where}: duplicate path after NFC+casefold "
                            f"normalization: {path!r} collides with "
                            f"record[{j}] {prev_path!r}")
                    else:
                        by_normalized[norm_key] = (i, path)
            if path.count("!") == 1:
                key = tuple(path.split("!", 1))
                if key in member_keys:
                    errors.append(
                        f"{where}: duplicate archive!member key "
                        f"{key[0]!r}!{key[1]!r} "
                        f"(first at record[{member_keys[key]}])")
                else:
                    member_keys[key] = i
    if errors:
        raise EnforcementError(errors)
    return by_path


def load_records_file(path):
    """Load a JSON records file and validate it (fail closed).

    Deliberately no allow_empty passthrough (Q178 R4): a file/CLI
    manifest is never legitimately empty, so `[]` always FAILs here.
    """
    with open(path, encoding="utf-8") as fh:
        return validate_records(json.load(fh))


def main(argv):
    if len(argv) != 2:
        print("usage: duplicate_path_enforcement.py <records.json>",
              file=sys.stderr)
        return 2
    try:
        by_path = load_records_file(argv[1])
    except (EnforcementError, OSError, json.JSONDecodeError) as exc:
        print(f"FAIL: {exc}")
        return 1
    print(f"PASS: {len(by_path)} records, no duplicate path / "
          f"archive!member, segment rules clean")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
