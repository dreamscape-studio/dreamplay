package com.winlator.core;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.util.Log;

import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.box64.Box64Preset;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.XEnvironment;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public abstract class WineInstaller {
    // CD1: generated pattern + sidecar manifest live beside non-main
    // patterns in opt/installed-wine (survives rootfs reinstall:
    // RootFSInstaller.clearOptDir keeps installed-wine).
    public static File containerPatternFile(Context context, WineInfo wineInfo) {
        File installedWineDir = RootFS.find(context).getInstalledWineDir();
        return new File(installedWineDir, "container-pattern-"+wineInfo.fullVersion()+".tzst");
    }

    public static File containerPatternManifestFile(Context context, WineInfo wineInfo) {
        File installedWineDir = RootFS.find(context).getInstalledWineDir();
        return new File(installedWineDir, "container-pattern-"+wineInfo.fullVersion()+".manifest.json");
    }

    // CD1: true when generation must run before container creation:
    // pattern or sidecar missing/unparseable, or sidecar stale
    // (schema, Wine version, rootfs version, pattern name/size).
    // Parsed as JSON, so whitespace/key order in the sidecar do not
    // matter; any doubt regenerates instead of trusting the cache.
    // EO1 (ED1 D2): size alone never proves identity. The pattern
    // must be non-empty and its SHA-256 must equal the sidecar's
    // patternSha256 (missing/malformed/unreadable also regenerate),
    // so a same-size different-content pattern, a 0-byte pattern,
    // and a new pattern left beside a stale manifest by a crash
    // mid-commit are all rejected. Cheap fields are checked first;
    // the pattern is hashed only if they all match.
    public static boolean needsContainerPatternGeneration(Context context, WineInfo wineInfo) {
        File patternFile = containerPatternFile(context, wineInfo);
        if (!patternFile.isFile() || patternFile.length() <= 0) return true;
        File manifestFile = containerPatternManifestFile(context, wineInfo);
        if (!manifestFile.isFile() || manifestFile.length() <= 0) return true;
        try {
            JSONObject manifest = new JSONObject(FileUtils.readString(manifestFile));
            if (manifest.optInt("schema", 0) != 1
                    || !wineInfo.fullVersion().equals(manifest.optString("wineFullVersion", ""))
                    || manifest.optInt("rootfsVersion", -1) != RootFS.find(context).getVersion()
                    || !patternFile.getName().equals(manifest.optString("patternFile", ""))
                    || manifest.optLong("patternBytes", -1) != patternFile.length()) {
                return true;
            }
            String expectedSha256 = manifest.optString("patternSha256", "");
            if (!isSha256Hex(expectedSha256)) return true;
            return !expectedSha256.equalsIgnoreCase(sha256Hex(patternFile));
        }
        catch (JSONException | IOException | RuntimeException e) {
            return true;
        }
    }

    private static boolean isSha256Hex(String value) {
        if (value == null || value.length() != 64) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    // EO2/D1+D6: required generate-mode env, applied LAST. Callers
    // must re-apply after any overrideEnvVars merge
    // (XServerDisplayActivity does), so a user/workaround override
    // can never clobber WINEPREFIX or re-enable Gecko/Mono.
    // WINEDLLOVERRIDES is merged, not overwritten: unrelated user
    // override groups survive verbatim, every group naming mscoree
    // or mshtml is dropped, and "mscoree,mshtml=d" is appended.
    // Case-variant keys are folded in and removed (env keys are
    // case-sensitive; a stray "winedlloverrides" must not shadow
    // intent). Idempotent: re-applying yields the same value.
    public static void applyRequiredGenerateEnv(EnvVars envVars, File rootDir) {
        ArrayList<String> caseVariantKeys = new ArrayList<>();
        String mergedOverrides = envVars.get("WINEDLLOVERRIDES");
        for (String key : envVars) {
            if ((key.equalsIgnoreCase("WINEPREFIX") || key.equalsIgnoreCase("WINEDLLOVERRIDES"))
                    && !key.equals("WINEPREFIX") && !key.equals("WINEDLLOVERRIDES")) {
                caseVariantKeys.add(key);
                if (key.equalsIgnoreCase("WINEDLLOVERRIDES") && !envVars.get(key).isEmpty()) {
                    mergedOverrides = mergedOverrides.isEmpty()
                            ? envVars.get(key) : mergedOverrides+";"+envVars.get(key);
                }
            }
        }
        for (String key : caseVariantKeys) envVars.remove(key);
        envVars.put("WINEPREFIX", rootDir+RootFS.WINEPREFIX);
        envVars.put("WINEDLLOVERRIDES", mergeWineDllOverrides(mergedOverrides));
    }

    // Wine syntax: groups separated by ';', each "dll[,dll...]=mode".
    // Keep a group only if it names neither mscoree nor mshtml
    // (case-insensitive, optional ".dll" suffix); malformed groups
    // with no '=' are dropped rather than passed through unchecked.
    static String mergeWineDllOverrides(String existing) {
        StringBuilder merged = new StringBuilder();
        if (existing != null) {
            for (String group : existing.split(";")) {
                String trimmed = group.trim();
                if (trimmed.isEmpty()) continue;
                int equalsIndex = trimmed.indexOf('=');
                if (equalsIndex <= 0) continue;
                boolean touchesRequired = false;
                for (String dll : trimmed.substring(0, equalsIndex).split(",")) {
                    String name = dll.trim().toLowerCase(Locale.ENGLISH);
                    if (name.endsWith(".dll")) name = name.substring(0, name.length()-4);
                    if (name.equals("mscoree") || name.equals("mshtml")) touchesRequired = true;
                }
                if (touchesRequired) continue;
                if (merged.length() > 0) merged.append(';');
                merged.append(trimmed);
            }
        }
        if (merged.length() > 0) merged.append(';');
        merged.append("mscoree,mshtml=d");
        return merged.toString();
    }

    public static void generateWineprefix(WineInfo wineInfo, XEnvironment environment) {
        Activity activity = (Activity)environment.getContext();
        RootFS rootFS = environment.getRootFS();
        final File rootDir = rootFS.getRootDir();
        final File installedWineDir = rootFS.getInstalledWineDir();
        // CD1: main Wine lives in /opt/wine and has path == null
        // (WineInfo.MAIN_WINE_INFO); only installed versions set a path.
        final boolean isMainWineVersion = wineInfo.path == null;
        if (!isMainWineVersion) rootFS.setWinePath(wineInfo.path);

        final File containerPatternDir = new File(installedWineDir, "/preinstall/container-pattern");
        // JH2 (GV3 residual 3): checked, fail closed. A stale
        // container-pattern dir that survives deletion would ship
        // its contents in the new pattern; a non-directory in its
        // place would make mkdirs() fail silently. Absent is ok
        // (deleteChecked); anything else must be gone, then the
        // recreated dir must be a real directory, not a symlink.
        if (!deleteChecked(containerPatternDir)
                || (!containerPatternDir.mkdirs() && !containerPatternDir.isDirectory())
                || FileUtils.isSymlink(containerPatternDir)
                || !containerPatternDir.isDirectory()) {
            Log.e("WineInstaller", "JH2: cannot reset container-pattern dir");
            AppUtils.showToast(activity, R.string.unable_to_install_wine);
            return;
        }

        File linkFile = new File(rootDir, RootFS.HOME_PATH);
        FileUtils.symlink(containerPatternDir.getPath(), linkFile.getPath());

        GuestProgramLauncherComponent guestProgramLauncherComponent = environment.getComponent(GuestProgramLauncherComponent.class);
        guestProgramLauncherComponent.setBox64Preset(Box64Preset.STABILITY);
        // CD1: explicit prefix initialisation, no Gecko/Mono download
        // prompts. The override is set here, in code, on the launcher's
        // own EnvVars (same pair as WineUtils.updateWineprefix);
        // generateWineprefix runs before startEnvironmentComponents,
        // and execGuestProgram copies these env vars at start, so the
        // mutation takes effect. Existing entries are preserved.
        EnvVars envVars = guestProgramLauncherComponent.getEnvVars();
        if (envVars == null) {
            envVars = new EnvVars();
            guestProgramLauncherComponent.setEnvVars(envVars);
        }
        applyRequiredGenerateEnv(envVars, rootDir);
        guestProgramLauncherComponent.setGuestExecutable("wine wineboot --init");

        final PreloaderDialog preloaderDialog = new PreloaderDialog(activity);
        guestProgramLauncherComponent.setTerminationCallback((status) -> Executors.newSingleThreadExecutor().execute(() -> {
            if (status > 0) {
                AppUtils.showToast(activity, R.string.unable_to_install_wine);
                // JH2 (GV3 residual 3): checked; a surviving
                // preinstall staging dir is quarantined out of its
                // trusted name, and double failure is logged.
                if (!deleteOrQuarantine(new File(installedWineDir, "/preinstall"))) {
                    Log.e("WineInstaller", "JH2: preinstall dir not removed after wineboot failure");
                }
                AppUtils.restartApplication(activity);
                return;
            }

            preloaderDialog.showOnUiThread(R.string.finishing_installation);
            FileUtils.writeString(new File(rootDir, RootFS.WINEPREFIX+"/.update-timestamp"), "disable\n");

            File userDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/users/xuser");
            File[] userFiles = userDir.listFiles();
            if (userFiles != null) {
                for (File userFile : userFiles) {
                    if (FileUtils.isSymlink(userFile)) {
                        // EO2/D6: checked. A surviving symlink here
                        // would ship in the pattern pointing outside
                        // the prefix; abort instead of compressing it.
                        String path = userFile.getPath();
                        File replacementDir = new File(path);
                        if (!deleteChecked(userFile)
                                || (!replacementDir.mkdirs() && !replacementDir.isDirectory())
                                || FileUtils.isSymlink(replacementDir)
                                || !replacementDir.isDirectory()) {
                            Log.e("WineInstaller", "EO2: cannot replace user symlink "+path);
                            AppUtils.showToast(activity, R.string.unable_to_install_wine);
                            if (!deleteOrQuarantine(new File(installedWineDir, "/preinstall"))) {
                                Log.e("WineInstaller", "JH2: preinstall dir not removed after symlink abort");
                            }
                            AppUtils.restartApplication(activity);
                            return;
                        }
                    }
                }
            }

            File containerPatternFile = new File(installedWineDir, "/preinstall/container-pattern-"+wineInfo.fullVersion()+".tzst");
            File movedPatternFile = new File(installedWineDir, containerPatternFile.getName());
            File manifestFile = containerPatternManifestFile(activity, wineInfo);
            File manifestTmpFile = new File(manifestFile.getPath()+".tmp");
            // GV1 combined commit (EO1 ordering + EO2 checked fs ops):
            // fail-closed at every crash point, no failure leaves a
            // trusted pattern+manifest pair, and no delete/rename
            // result is assumed:
            //   1. compress to the preinstall staging path and
            //      prepare the manifest .tmp against the staged
            //      pattern (same basename; rename does not change
            //      bytes/SHA-256). The old pair is still intact, and
            //      a stray .tmp is never trusted by staleness.
            //   2. delete the stale manifest and old pattern
            //      (checked; quarantine rename as fallback, EO2 D6)
            //      BEFORE the new pattern becomes visible, so
            //      renameTo never has to overwrite. From here a
            //      crash leaves no manifest, so staleness
            //      regenerates.
            //   3. rename pattern (verified), clear+rename the
            //      installed Wine dir for non-main versions
            //      (checked, EO2 D6), then rename manifest .tmp
            //      into place last (verified). Only then does a
            //      complete new pair exist; the SHA-256 staleness
            //      check (EO1 D2) is the backstop for any crash or
            //      failed delete that still leaves a mismatched pair.
            // Any failure below deletes (checked, quarantine
            // fallback) staging pattern, final pattern, manifest
            // and .tmp: an unrecorded or partially recorded pattern
            // must never be extracted.
            boolean committed = false;
            try {
                TarCompressorUtils.compress(TarCompressorUtils.Type.ZSTD, new File(rootDir, RootFS.WINEPREFIX), containerPatternFile, MainActivity.CONTAINER_PATTERN_COMPRESSION_LEVEL);

                boolean manifestPrepared = containerPatternFile.isFile()
                        && containerPatternFile.length() > 0
                        && writeContainerPatternManifest(rootFS, wineInfo, isMainWineVersion,
                                containerPatternFile, manifestFile, new File(rootDir, RootFS.WINEPREFIX));
                if (manifestPrepared) {
                    boolean manifestCleared = deleteOrQuarantine(manifestFile);
                    boolean patternCleared = deleteOrQuarantine(movedPatternFile);
                    if (manifestCleared && patternCleared
                            && !manifestFile.exists() && !movedPatternFile.exists()) {
                        boolean patternMoved = containerPatternFile.renameTo(movedPatternFile)
                                && movedPatternFile.isFile() && movedPatternFile.length() > 0
                                && !containerPatternFile.exists();
                        // CD1: main version has no installed Wine dir to rename.
                        // EO2/D6: clear the old installed dir first (checked,
                        // no quarantine: a "*.eo2-rejected" wine dir would be
                        // listed as an installed version), verify the rename.
                        // JH2 (GV3 residual 2): never delete-before-rename
                        // when source and target are the same directory.
                        // WineInfo.fromIdentifier sets path to
                        // installedWineDir/identifier, exactly the target,
                        // so regeneration of an installed version would
                        // delete the installed Wine and then fail closed.
                        // Canonical comparison (symlinks/.. resolved):
                        // equal = already in place, require a real dir
                        // and move nothing; nested either way or
                        // uncanonicalisable = refuse without deleting
                        // (deleting the target would destroy the source).
                        File installedWineTargetDir = new File(installedWineDir, wineInfo.identifier());
                        boolean wineMoved;
                        if (isMainWineVersion) {
                            wineMoved = true;
                        }
                        else if (!patternMoved) {
                            wineMoved = false;
                        }
                        else {
                            File wineSourceDir = new File(wineInfo.path);
                            if (isSameCanonicalPath(wineSourceDir, installedWineTargetDir)) {
                                wineMoved = installedWineTargetDir.isDirectory();
                            }
                            else if (isCanonicalPathNested(wineSourceDir, installedWineTargetDir)) {
                                Log.e("WineInstaller", "JH2: refusing nested Wine dir move "
                                        +wineSourceDir.getPath()+" -> "+installedWineTargetDir.getPath());
                                wineMoved = false;
                            }
                            else {
                                wineMoved = deleteChecked(installedWineTargetDir)
                                        && wineSourceDir.renameTo(installedWineTargetDir)
                                        && installedWineTargetDir.isDirectory();
                            }
                        }
                        committed = patternMoved && wineMoved
                                && manifestTmpFile.renameTo(manifestFile)
                                && manifestFile.isFile() && manifestFile.length() > 0
                                && !manifestTmpFile.exists();
                    }
                }
            }
            catch (RuntimeException e) {
                committed = false;
            }
            if (!committed) {
                // JH2 (GV3 residual 3): every quarantine return is
                // consumed. Double failure on a trusted name is the
                // last-resort limit: it is logged by path here (and
                // inside deleteChecked/quarantine), and the SHA-256
                // staleness check remains the backstop that forces
                // regeneration instead of trusting a surviving pair.
                boolean stagingGone = deleteOrQuarantine(containerPatternFile);
                boolean patternGone = deleteOrQuarantine(movedPatternFile);
                boolean manifestGone = deleteOrQuarantine(manifestFile);
                boolean tmpGone = deleteOrQuarantine(manifestTmpFile);
                if (!stagingGone || !patternGone || !manifestGone || !tmpGone) {
                    Log.e("WineInstaller", "JH2: commit cleanup incomplete staging="+stagingGone
                            +" pattern="+patternGone+" manifest="+manifestGone+" tmp="+tmpGone);
                }
            }

            if (!deleteOrQuarantine(new File(installedWineDir, "/preinstall"))) {
                Log.e("WineInstaller", "JH2: preinstall dir not deleted");
            }

            preloaderDialog.closeOnUiThread();
            AppUtils.RestartApplicationOptions options = new AppUtils.RestartApplicationOptions();
            options.selectedMenuItemId = R.id.menu_item_settings;
            AppUtils.restartApplication(activity, options);
        }));
    }

    // CD1: sidecar manifest emission (schema 1, licence-inventory-
    // regenerated.md). Walks the generated prefix before the
    // preinstall dir is deleted, records every file/symlink with
    // bytes + SHA-256 + a conservative class, and writes the JSON
    // to manifestFile+".tmp" only; the caller renames it into place
    // as the last commit step (EO1 ordering, see generateWineprefix).
    // Any unreadable directory/file, empty prefix, or write failure
    // returns false and the caller deletes (checked, quarantine
    // fallback) pattern+manifest+tmp.
    // Classification never invents a
    // licence: a wine-pe entry is only claimed when its hash equals
    // the same-named file in the Wine tree it was generated from;
    // anything unmatched is "other"/unclassified and blocks the
    // licence gate until reviewed. PE CompanyName is NOT scanned
    // here, so counts.proprietaryCompanyName is null (unchecked),
    // never a fabricated 0.
    private static boolean writeContainerPatternManifest(RootFS rootFS, WineInfo wineInfo,
            boolean isMainWineVersion, File patternFile, File manifestFile, File prefixDir) {
        File tmpFile = new File(manifestFile.getPath()+".tmp");
        try {
            if (!prefixDir.isDirectory()) return false;
            File wineSourceDir = isMainWineVersion
                    ? new File(rootFS.getRootDir(), "/opt/wine")
                    : new File(rootFS.getInstalledWineDir(), wineInfo.identifier());
            String wineSourcePrefix = isMainWineVersion ? "/opt/wine" : wineInfo.identifier();

            JSONArray files = new JSONArray();
            JSONObject counts = new JSONObject();
            counts.put("total", 0);
            counts.put("wine-pe", 0);
            counts.put("generated-registry", 0);
            counts.put("generated-data", 0);
            counts.put("font", 0);
            counts.put("other", 0);
            counts.put("unclassified", 0);
            counts.put("proprietaryCompanyName", JSONObject.NULL);
            collectManifestFiles(prefixDir, prefixDir, wineSourceDir, wineSourcePrefix, files, counts);
            // EO1 (ED1 D3): an empty inventory is not a manifest.
            // A readable-but-empty prefix (or a walk that recorded
            // nothing) must fail closed, never bless the pattern.
            if (counts.optInt("total") <= 0) return false;

            JSONObject manifest = new JSONObject();
            manifest.put("schema", 1);
            manifest.put("wineFullVersion", wineInfo.fullVersion());
            manifest.put("wineIdentifier", wineInfo.identifier());
            manifest.put("rootfsVersion", rootFS.getVersion());
            manifest.put("generatedAt", Instant.now().toString());
            manifest.put("generator", "wine wineboot --init (WINEDLLOVERRIDES=mscoree,mshtml=d)");
            manifest.put("patternFile", patternFile.getName());
            manifest.put("patternBytes", patternFile.length());
            manifest.put("patternSha256", sha256Hex(patternFile));
            manifest.put("proprietaryCompanyNameChecked", false);
            manifest.put("files", files);
            manifest.put("counts", counts);

            // GV1: EO1 prepare-only + EO2 checked fs ops. Clear a
            // stale .tmp first (checked) so the write never appends
            // to or trusts leftovers. The existing manifest is NOT
            // cleared here: the old pair stays intact until the
            // caller's step 2 clears it (checked) before the final
            // rename, so that rename never has to overwrite.
            if (!deleteChecked(tmpFile)) return false;
            if (!FileUtils.writeString(tmpFile, manifest.toString(2)+"\n")
                    || !tmpFile.isFile() || tmpFile.length() <= 0) {
                if (!deleteOrQuarantine(tmpFile)) {
                    Log.e("WineInstaller", "JH2: manifest tmp not removed");
                }
                return false;
            }
            return true;
        }
        catch (JSONException | IOException | RuntimeException e) {
            if (!deleteOrQuarantine(tmpFile)) {
                Log.e("WineInstaller", "JH2: manifest tmp not removed");
            }
            return false;
        }
    }

    private static void collectManifestFiles(File dir, File prefixDir, File wineSourceDir,
            String wineSourcePrefix, JSONArray files, JSONObject counts)
            throws JSONException, IOException {
        File[] children = dir.listFiles();
        // EO1 (ED1 D3): listFiles() returns null for a missing or
        // unreadable directory (a provably empty directory returns
        // an empty array). Silently returning here produced a
        // partial/empty manifest that still succeeded and kept the
        // pattern. Throw instead: writeContainerPatternManifest
        // returns false and the caller deletes pattern+manifest.
        if (children == null) {
            throw new IOException("Cannot list manifest directory: "+dir.getPath());
        }
        ArrayList<File> sorted = new ArrayList<>();
        Collections.addAll(sorted, children);
        sorted.sort((a, b) -> a.getName().compareTo(b.getName()));
        for (File file : sorted) {
            if (!FileUtils.isSymlink(file) && file.isDirectory()) {
                collectManifestFiles(file, prefixDir, wineSourceDir, wineSourcePrefix, files, counts);
                continue;
            }
            String relativePath = prefixDir.toPath().relativize(file.toPath()).toString()
                    .replace(File.separatorChar, '/');
            JSONObject entry = new JSONObject();
            entry.put("path", ".wine/"+relativePath);
            if (FileUtils.isSymlink(file)) {
                String symlinkTarget = FileUtils.readSymlink(file);
                // EO1 (ED1 D3): an unreadable symlink target is an
                // incomplete inventory entry, not a recorded one.
                // JH2 (GV3 residual 1): FileUtils.readSymlink
                // returns "" on IOException, never null (repo
                // verified), so the empty-string arm is the one
                // that fires; the walk fails closed before classify,
                // and classify itself now also throws on "".
                if (symlinkTarget == null || symlinkTarget.isEmpty()) {
                    throw new IOException("Cannot read manifest symlink: "+file.getPath());
                }
                entry.put("bytes", 0);
                entry.put("sha256", "");
                entry.put("symlinkTarget", symlinkTarget);
                classifyManifestEntry(entry, relativePath, null, symlinkTarget,
                        wineSourceDir, wineSourcePrefix, counts);
            }
            else {
                // EO1 (ED1 D3): only regular files may be recorded.
                // A vanished entry or a special file (fifo/socket/
                // device) fails closed instead of being hashed
                // (blocking) or silently misrecorded; an unreadable
                // regular file throws out of sha256Hex.
                if (!file.isFile()) {
                    throw new IOException("Not a regular manifest file: "+file.getPath());
                }
                long bytes = file.length();
                String sha256 = sha256Hex(file);
                if (file.length() != bytes) {
                    throw new IOException("Manifest file changed while hashing: "+file.getPath());
                }
                entry.put("bytes", bytes);
                entry.put("sha256", sha256);
                classifyManifestEntry(entry, relativePath, sha256, null,
                        wineSourceDir, wineSourcePrefix, counts);
            }
            files.put(entry);
            counts.put("total", counts.optInt("total")+1);
        }
    }

    private static void classifyManifestEntry(JSONObject entry, String relativePath, String sha256,
            String symlinkTarget, File wineSourceDir, String wineSourcePrefix, JSONObject counts)
            throws JSONException, IOException {
        String lowerPath = relativePath.toLowerCase(Locale.ENGLISH);
        String fileName = new File(relativePath).getName();
        String lowerName = fileName.toLowerCase(Locale.ENGLISH);
        String entryClass = "other";
        String source = "";
        String licence = "";
        // JH2 (GV3 residual 1): "" is FileUtils.readSymlink's
        // unreadable-target sentinel, not a target. The walk
        // already throws on it; classify throws too so no caller
        // can turn an unreadable users/dosdevices symlink (e.g.
        // alias.txt -> evil.dll) into "generated-data" by passing
        // the sentinel through. Null still means "regular file".
        if (symlinkTarget != null && symlinkTarget.isEmpty()) {
            throw new IOException("Cannot classify unreadable symlink: "+relativePath);
        }
        boolean isSymlink = symlinkTarget != null;
        // EO2/D4: PE-ness is judged before any generated-data blanket,
        // by name AND by symlink target, so a planted DLL under
        // drive_c/users/, a dosdevices/ payload, or a symlink alias
        // (any name) pointing at a PE can never hide from the
        // unclassified count. Such entries are "other" unless the
        // hash-verified wine-pe branch below claims them.
        String lowerTargetName = isSymlink
                ? new File(symlinkTarget.replace('\\', '/')).getName().toLowerCase(Locale.ENGLISH)
                : "";
        boolean peLike = isPeFileName(lowerName) || isPeFileName(lowerTargetName);
        boolean inWindowsTree = lowerPath.startsWith("drive_c/windows/");

        boolean geckoOrMonoPayload = lowerPath.startsWith("drive_c/windows/system32/gecko/")
                || lowerPath.startsWith("drive_c/windows/mono/");
        if (geckoOrMonoPayload) {
            // Suppressed by WINEDLLOVERRIDES; present = gate failure.
            entryClass = "other";
        }
        else if (relativePath.equals("system.reg") || relativePath.equals("user.reg")
                || relativePath.equals("userdef.reg")) {
            entryClass = "generated-registry";
        }
        else if (!peLike && (relativePath.equals(".update-timestamp")
                || lowerPath.startsWith("dosdevices/")
                || lowerPath.startsWith("drive_c/users/")
                || (isSymlink && !inWindowsTree))) {
            // Non-PE generated data only: drive-letter symlinks,
            // user-profile data, and non-PE symlinks outside the
            // windows tree. A symlink inside drive_c/windows/ (even
            // non-PE-named) stays "other" for licence review.
            entryClass = "generated-data";
        }
        else if (!isSymlink && lowerPath.startsWith("drive_c/windows/fonts/")) {
            // Named-source matching is a gate step; no licence claimed.
            entryClass = "font";
        }
        else if (!isSymlink && sha256 != null && isPeFileName(lowerName)
                && (lowerPath.startsWith("drive_c/windows/system32/")
                        || lowerPath.startsWith("drive_c/windows/syswow64/"))) {
            String archDir = lowerPath.startsWith("drive_c/windows/system32/")
                    ? "x86_64-windows" : "i386-windows";
            File sourceFile = new File(wineSourceDir, "lib/wine/"+archDir+"/"+fileName);
            // EO2/D5: source is claimed only on hash equality. An
            // unmatched/tampered PE keeps source="" (the candidate
            // path is derivable from name+arch; it is not asserted).
            if (sourceFile.isFile() && sha256.equals(sha256Hex(sourceFile))) {
                entryClass = "wine-pe";
                source = wineSourcePrefix+"/lib/wine/"+archDir+"/"+fileName;
                licence = "LGPL-2.1-or-later";
            }
        }

        entry.put("class", entryClass);
        entry.put("source", source);
        entry.put("licence", licence);
        counts.put(entryClass, counts.optInt(entryClass)+1);
        if (entryClass.equals("other") || (entryClass.equals("font") && licence.isEmpty())) {
            counts.put("unclassified", counts.optInt("unclassified")+1);
        }
    }

    // EO2/D6: checked delete. Absent (and not a broken symlink) is
    // success; directories delete recursively via FileUtils; the
    // result is verified against the filesystem, never assumed
    // from the return value alone.
    static boolean deleteChecked(File file) {
        if (file == null) return false;
        if (!file.exists() && !FileUtils.isSymlink(file)) return true;
        boolean deleted;
        if (file.isDirectory() && !FileUtils.isSymlink(file)) deleted = FileUtils.delete(file);
        else deleted = file.delete();
        boolean gone = !file.exists() && !FileUtils.isSymlink(file);
        if (!deleted || !gone) {
            Log.e("WineInstaller", "EO2: delete failed for "+file.getPath());
            return false;
        }
        return true;
    }

    // Last resort when a fail-closed delete fails: rename the file
    // out of its trusted name (checked), so neither the staleness
    // check nor the extractor can pick it up. Returns success.
    static boolean quarantine(File file) {
        if (file == null || (!file.exists() && !FileUtils.isSymlink(file))) return true;
        File quarantined = new File(file.getPath()+".eo2-rejected");
        boolean renamed = deleteChecked(quarantined)
                && file.renameTo(quarantined)
                && !file.exists() && !FileUtils.isSymlink(file);
        Log.e("WineInstaller", "EO2: quarantine "+(renamed ? "ok" : "FAILED")
                +" for "+file.getPath());
        return renamed;
    }

    // JH2 (GV3 residual 3): the only delete-or-quarantine form.
    // Every quarantine return in this file is consumed through
    // here, so no caller can silently ignore a failed last-resort
    // rename. True only when the trusted name is verified gone.
    static boolean deleteOrQuarantine(File file) {
        return deleteChecked(file) || quarantine(file);
    }

    // JH2 (GV3 residual 2): canonical path or null when it cannot
    // be resolved. Canonicalisation resolves symlinks in existing
    // components and "."/".." lexically, so alias spellings of the
    // installed Wine dir compare equal to the target.
    private static String canonicalPathOrNull(File file) {
        if (file == null) return null;
        try {
            return file.getCanonicalPath();
        }
        catch (IOException e) {
            return null;
        }
    }

    static boolean isSameCanonicalPath(File first, File second) {
        String firstPath = canonicalPathOrNull(first);
        String secondPath = canonicalPathOrNull(second);
        return firstPath != null && firstPath.equals(secondPath);
    }

    // True when either canonical path is an ancestor of the other
    // (equal counts as nested; callers check equality first), or
    // when either cannot be canonicalised: in all those cases a
    // delete-before-rename could destroy the source, so the move
    // must be refused. Separator-bounded, so "wine-1" is not an
    // ancestor of "wine-10".
    static boolean isCanonicalPathNested(File first, File second) {
        String firstPath = canonicalPathOrNull(first);
        String secondPath = canonicalPathOrNull(second);
        if (firstPath == null || secondPath == null) return true;
        String firstPrefix = firstPath.endsWith(File.separator)
                ? firstPath : firstPath+File.separator;
        String secondPrefix = secondPath.endsWith(File.separator)
                ? secondPath : secondPath+File.separator;
        return firstPath.equals(secondPath)
                || firstPath.startsWith(secondPrefix)
                || secondPath.startsWith(firstPrefix);
    }

    private static boolean isPeFileName(String lowerName) {
        return lowerName.endsWith(".dll") || lowerName.endsWith(".exe")
                || lowerName.endsWith(".cpl") || lowerName.endsWith(".ocx")
                || lowerName.endsWith(".acm") || lowerName.endsWith(".drv")
                || lowerName.endsWith(".tlb") || lowerName.endsWith(".ax")
                || lowerName.endsWith(".com") || lowerName.endsWith(".sys");
    }

    private static String sha256Hex(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long expectedBytes = file.length();
            long readBytes = 0;
            try (InputStream inStream = new FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = inStream.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                    readBytes += read;
                }
            }
            // EO1: a short/overlong read (truncation, growth, or a
            // failing stream that ends early) must not yield a hash
            // of different bytes than the recorded length claims.
            if (readBytes != expectedBytes) {
                throw new IOException("Short read while hashing: "+file.getPath());
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(Locale.ENGLISH, "%02x", b));
            return hex.toString();
        }
        catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    public static void extractWineFileForInstallAsync(Context context, Uri uri, Callback<File> callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            File destination = new File(RootFS.find(context).getInstalledWineDir(), "/preinstall/wine");
            // JH2 (GV3 residual 3): checked, fail closed. Extracting
            // over a surviving destination would mix stale files
            // into the new Wine tree that findWineVersionAsync then
            // blesses; mkdirs failure must not extract into a
            // missing/symlinked destination either.
            if (!deleteChecked(destination)
                    || (!destination.mkdirs() && !destination.isDirectory())
                    || FileUtils.isSymlink(destination)
                    || !destination.isDirectory()) {
                Log.e("WineInstaller", "JH2: cannot reset Wine extract destination");
                if (callback != null) callback.call(null);
                return;
            }
            boolean success = TarCompressorUtils.extract(TarCompressorUtils.Type.XZ, context, uri, destination);
            if (!success && !deleteOrQuarantine(destination)) {
                Log.e("WineInstaller", "JH2: failed Wine extract not removed");
            }
            if (callback != null) callback.call(success ? destination : null);
        });
    }

    public static void findWineVersionAsync(Context context, File wineDir, Callback<WineInfo> callback) {
        if (wineDir == null || !wineDir.isDirectory()) {
            callback.call(null);
            return;
        }
        File[] files = wineDir.listFiles();
        if (files == null || files.length == 0) {
            callback.call(null);
            return;
        }

        if (files.length == 1) {
            if (!files[0].isDirectory()) {
                callback.call(null);
                return;
            }
            wineDir = files[0];
            files = wineDir.listFiles();
            if (files == null || files.length == 0) {
                callback.call(null);
                return;
            }
        }

        File binDir = null;
        for (File file : files) {
            if (file.isDirectory() && file.getName().equals("bin")) {
                binDir = file;
                break;
            }
        }

        if (binDir == null) {
            callback.call(null);
            return;
        }

        File wineBin = new File(binDir, "wine");
        File wineBin64 = new File(binDir, "wine64");

        if (!wineBin.isFile()) {
            callback.call(null);
            return;
        }

        final boolean is64Bit = (wineBin64.isFile() && ElfHelper.is64Bit(wineBin64)) || ElfHelper.is64Bit(wineBin);
        if (!is64Bit) {
            callback.call(null);
            return;
        }

        RootFS rootFS = RootFS.find(context);
        File rootDir = rootFS.getRootDir();
        String wineBinPath = wineBin64.isFile() ? wineBin64.getPath() : wineBin.getPath();
        final String winePath = wineDir.getPath();

        final AtomicReference<WineInfo> wineInfoRef = new AtomicReference<>();
        Callback<String> debugCallback = (line) -> {
            Pattern pattern = Pattern.compile("^wine\\-([0-9\\.]+)\\-?([0-9\\.]+)?", Pattern.CASE_INSENSITIVE);
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                String version = matcher.group(1);
                String subversion = matcher.groupCount() >= 2 ? matcher.group(2) : null;
                wineInfoRef.set(new WineInfo(version, subversion, winePath));
            }
        };

        ProcessHelper.addDebugCallback(debugCallback);

        File linkFile = new File(rootDir, RootFS.HOME_PATH);
        // EO2/D6: checked, but never recursively delete a real
        // directory here -- only a symlink/file may be replaced.
        if ((linkFile.isDirectory() && !FileUtils.isSymlink(linkFile))
                || !deleteChecked(linkFile)) {
            ProcessHelper.removeDebugCallback(debugCallback);
            callback.call(null);
            return;
        }
        FileUtils.symlink(wineDir, linkFile);

        XEnvironment environment = new XEnvironment(context, rootFS);
        GuestProgramLauncherComponent guestProgramLauncherComponent = new GuestProgramLauncherComponent();
        guestProgramLauncherComponent.setGuestExecutable(wineBinPath+" --version");
        guestProgramLauncherComponent.setTerminationCallback((status) -> {
            callback.call(wineInfoRef.get());
            ProcessHelper.removeDebugCallback(debugCallback);
        });
        environment.addComponent(guestProgramLauncherComponent);
        environment.startEnvironmentComponents();
    }

    public static ArrayList<WineInfo> getInstalledWineInfos(Context context) {
        ArrayList<WineInfo> wineInfos = new ArrayList<>();
        wineInfos.add(WineInfo.MAIN_WINE_INFO);
        File installedWineDir = RootFS.find(context).getInstalledWineDir();

        File[] files = installedWineDir.listFiles();
        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                if (name.startsWith("wine")) wineInfos.add(WineInfo.fromIdentifier(context, name));
            }
        }

        return wineInfos;
    }
}
