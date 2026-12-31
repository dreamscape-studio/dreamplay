package com.winlator.core;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.PopupMenu;
import android.widget.Spinner;

import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.xenvironment.RootFS;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

public abstract class GeneralComponents {
    public enum InstallMode {DOWNLOAD, FILE, BOTH}
    // DreamPlay AB1: components are downloaded only from DreamPlay's own
    // GitHub release, never from upstream. The release must contain
    // manifest.json, manifest.json.sig and the flat .tzst assets the signed
    // manifest lists. Until that release exists and the signing key below
    // is pinned, downloads stay disabled (fail closed); builtin components
    // and user-supplied files are unaffected.
    private static final String COMPONENT_RELEASE_BASE_URL = "https://github.com/dreamscape-studio/dreamplay/releases/download/components-v1/";
    // Base64 X.509 SubjectPublicKeyInfo of the EC P-256 component-manifest
    // signing key (SPKI SHA-256
    // 54798ca60c80888e75c5d696c44e460129305cfed9ac86f75b88cb966c8ed923).
    // EC P-256, not Ed25519: minSdk 26, Android Ed25519 needs API 33 (the
    // Ed25519 pin for profiles/trees/supply-chain lives in core.ManifestKeys).
    // The private key is held offline by the publisher and never enters the
    // repo/APK/CI. Pinning the key alone enables nothing until the signed
    // components-v1 GitHub release exists; a missing/unsigned/tampered
    // manifest still offers no downloads (fail closed in ComponentManifest).
    private static final String COMPONENT_MANIFEST_PUBLIC_KEY_B64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE82P5y6R+c7aFeH3UEocwJQwk+lE3XfDzEKC6To1LxrRo3k3eSiycOH7WToOOq25yqDYPx+j10dHDNKLLDY8KvQ==";
    // Dropped upstream builds (lane-sec/lane-delete verdict). Hard-denied in
    // code so no manifest, however produced, can ever offer them again.
    private static final java.util.Set<String> DROPPED_COMPONENT_FILENAMES =
            new java.util.HashSet<>(Arrays.asList(
                    "box64-0.3.5.tzst", "box64-0.3.7.tzst",
                    "turnip-24.1.0.tzst", "turnip-25.0.0.tzst", "turnip-26.0.3.tzst",
                    "wined3d-4.21.tzst", "wined3d-7.8.tzst", "wined3d-10.0.tzst"));

    public enum Type {
        BOX64, TURNIP, DXVK, VKD3D, WINED3D, SOUNDFONT, ADRENOTOOLS_DRIVER;

        private String lowerName() {
            return name().toLowerCase(Locale.ENGLISH);
        }

        private String title() {
            switch (this) {
                case BOX64:
                    return "Box64";
                case TURNIP:
                    return "Turnip";
                case DXVK:
                    return "DXVK";
                case VKD3D:
                    return "VKD3D";
                case WINED3D:
                    return "WineD3D";
                case SOUNDFONT:
                    return "SoundFont";
                case ADRENOTOOLS_DRIVER:
                    return "Adrenotools Driver";
            }

            return "";
        }

        private String assetFolder() {
            switch (this) {
                case BOX64:
                    return "box64";
                case TURNIP:
                    return "graphics_driver";
                case WINED3D:
                case DXVK:
                case VKD3D:
                    return "dxwrapper";
                case SOUNDFONT:
                    return "soundfont";
            }

            return "";
        }

        private File getSource(Context context, String identifier) {
            File componentDir = getComponentDir(this, context);
            switch (this) {
                case SOUNDFONT:
                    return new File(componentDir, identifier+".sf2");
                case ADRENOTOOLS_DRIVER:
                    return new File(componentDir, identifier);
                default:
                    return new File(componentDir, lowerName()+"-"+identifier+".tzst");
            }
        }

        public File getDestination(Context context) {
            File rootDir = RootFS.find(context).getRootDir();
            switch (this) {
                case DXVK:
                case VKD3D:
                case WINED3D:
                    return new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows");
                case SOUNDFONT:
                    File destination = new File(context.getCacheDir(), "soundfont");
                    if (!destination.isDirectory()) destination.mkdirs();
                    return destination;
                default:
                    return rootDir;
            }
        }

        // Download is offered only for types DreamPlay itself hosts in the
        // signed release. TURNIP and WINED3D downloads are disabled until
        // DreamPlay rebuilds and hosts them: every upstream build of both
        // was dropped, so offering a download would re-offer dropped code.
        // They remain installable from a user-supplied file.
        private boolean isDownloadEnabled() {
            return this == BOX64 || this == DXVK || this == VKD3D;
        }

        private InstallMode getInstallMode() {
            InstallMode installMode;
            if (this == Type.SOUNDFONT || this == ADRENOTOOLS_DRIVER
                    || !isDownloadEnabled()) {
                installMode = InstallMode.FILE;
            }
            else if (this == Type.DXVK || this == Type.VKD3D) {
                installMode = InstallMode.BOTH;
            }
            else installMode = InstallMode.DOWNLOAD;
            return installMode;
        }

        private boolean isVersioned() {
            return this == BOX64 || this == TURNIP || this == DXVK || this == VKD3D || this == WINED3D;
        }
    }

    public static ArrayList<String> getBuiltinComponentNames(Type type) {
        String[] items = new String[0];

        switch (type) {
            case BOX64:
                items = new String[]{DefaultVersion.BOX64};
                break;
            case TURNIP:
                items = new String[]{DefaultVersion.TURNIP};
                break;
            case DXVK:
                items = new String[]{DefaultVersion.MINOR_DXVK, DefaultVersion.MAJOR_DXVK};
                break;
            case VKD3D:
                items = new String[]{DefaultVersion.VKD3D};
                break;
            case WINED3D:
                items = new String[]{DefaultVersion.WINED3D};
                break;
            case SOUNDFONT:
                items = new String[]{DefaultVersion.SOUNDFONT};
                break;
            case ADRENOTOOLS_DRIVER:
                items = new String[]{"System"};
                break;
        }

        return new ArrayList<>(Arrays.asList(items));
    }

    public static File getComponentDir(Type type, Context context) {
        File file = new File(context.getFilesDir(), "/installed_components/"+type.lowerName());
        if (!file.isDirectory()) file.mkdirs();
        return file;
    }

    public static ArrayList<String> getInstalledComponentNames(Type type, Context context) {
        File componentDir = getComponentDir(type, context);
        ArrayList<String> result = new ArrayList<>();

        String[] names;
        if (componentDir.isDirectory() && (names = componentDir.list()) != null) {
            for (String name : names) result.add(parseDisplayText(type, name));
        }
        return result;
    }

    public static boolean isBuiltinComponent(Type type, String identifier) {
        for (String builtinComponentName : getBuiltinComponentNames(type)) {
            if (builtinComponentName.equalsIgnoreCase(identifier)) return true;
        }
        return false;
    }

    public static String getDefinitivePath(Type type, Context context, String identifier) {
        if (identifier.isEmpty()) return null;
        if (type == Type.SOUNDFONT && isBuiltinComponent(type, identifier)) {
            File destination = type.getDestination(context);
            FileUtils.clear(destination);

            String filename = identifier+".sf2";
            destination = new File(destination, filename);
            FileUtils.copy(context, type.assetFolder()+"/"+filename, destination);
            return destination.getPath();
        }
        else if (type == Type.ADRENOTOOLS_DRIVER) {
            if (isBuiltinComponent(type, identifier)) return null;
            File source = type.getSource(context, identifier);
            File[] manifestFiles = source.listFiles((file, name) -> name.endsWith(".json"));
            if (manifestFiles != null) {
                try {
                    JSONObject manifestJSONObject = new JSONObject(FileUtils.readString(manifestFiles[0]));
                    String libraryName = manifestJSONObject.optString("libraryName", "");
                    File libraryFile = new File(source, libraryName);
                    return libraryFile.isFile() ? libraryFile.getPath() : null;
                }
                catch (JSONException e) {
                    return null;
                }
            }
        }

        return type.getSource(context, identifier).getPath();
    }

    public static void extractFile(Type type, Context context, String identifier, String defaultVersion) {
        extractFile(type, context, identifier, defaultVersion, null);
    }

    public static void extractFile(Type type, Context context, String identifier, String defaultVersion, TarCompressorUtils.OnExtractFileListener onExtractFileListener) {
        File destination = type.getDestination(context);

        if (isBuiltinComponent(type, identifier)) {
            String sourcePath = type.assetFolder()+"/"+type.lowerName()+"-"+identifier+".tzst";
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, sourcePath, destination, onExtractFileListener);
        }
        else {
            File componentDir = getComponentDir(type, context);
            File source = new File(componentDir, type.lowerName()+"-"+identifier+".tzst");
            boolean success = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, source, destination, onExtractFileListener);
            if (!success) {
                String sourcePath = type.assetFolder()+"/"+type.lowerName()+"-"+defaultVersion+".tzst";
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, sourcePath, destination, onExtractFileListener);
            }
        }
    }

    private static String parseDisplayText(Type type, String filename) {
        return filename.replace(type.lowerName()+"-", "").replace(".tzst", "").replace(".sf2", "");
    }

    private static void downloadComponentFile(final Type type, final ComponentManifest.Entry entry, final Spinner spinner, final String defaultItem) {
        final Activity activity = (Activity)spinner.getContext();
        if (!type.isDownloadEnabled()
                || DROPPED_COMPONENT_FILENAMES.contains(entry.filename)
                || !entry.type.equals(type.lowerName())) {
            AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
            return;
        }
        File componentDir = getComponentDir(type, activity);
        File destination = new File(componentDir, entry.filename);
        // Download beside the destination, never over it: the previously
        // installed version stays intact until the new file verifies.
        File partial = new File(componentDir, entry.filename+".part");
        if (partial.isFile()) partial.delete();
        HttpUtils.download(activity, COMPONENT_RELEASE_BASE_URL+entry.filename, partial, (success) -> {
            if (success && ComponentManifest.verifyFile(partial, entry)) {
                if (destination.isFile()) destination.delete();
                if (partial.renameTo(destination)) {
                    loadSpinner(type, spinner, parseDisplayText(type, entry.filename), defaultItem);
                    return;
                }
            }
            if (partial.isFile()) partial.delete();
            AppUtils.showToast(activity, success
                    ? R.string.component_verification_failed
                    : R.string.a_network_error_occurred);
        });
    }

    private static void installFromPackagedFile(Context context, TarCompressorUtils.Type compressedType, final Type type, File originFile, String identifier, JSONArray filesJSONArray) throws JSONException {
        File componentDir = getComponentDir(type, context);
        File tempDir = new File(componentDir, type.lowerName()+"-"+identifier);
        if (tempDir.isDirectory()) FileUtils.delete(tempDir);
        tempDir.mkdirs();

        for (int i = 0; i < filesJSONArray.length(); i++) {
            JSONObject fileJSONObject = filesJSONArray.getJSONObject(i);
            String target = fileJSONObject.getString("target");
            File file = null;

            if (target.contains("system32")) {
                file = new File(tempDir, "system32/"+FileUtils.getName(target));
            }
            else if (target.contains("syswow64")) {
                file = new File(tempDir, "syswow64/"+FileUtils.getName(target));
            }

            if (file != null) {
                File parent = file.getParentFile();
                parent.mkdirs();
                final String source = fileJSONObject.getString("source");
                TarCompressorUtils.extract(compressedType, originFile, tempDir, (destination, size) -> destination.getPath().endsWith(source) ? destination : null);
            }
        }

        String filename = type.lowerName()+"-"+identifier+".tzst";
        File destination = new File(componentDir, filename);
        TarCompressorUtils.compress(TarCompressorUtils.Type.ZSTD, new File(tempDir, "/."), destination, MainActivity.CONTAINER_PATTERN_COMPRESSION_LEVEL);
        FileUtils.delete(tempDir);
    }

    private static void openFileForInstall(final MainActivity activity, final Type type, final Spinner spinner, final String defaultItem) {
        activity.setOpenFileCallback((uri) -> {
            String path = FileUtils.getFilePathFromUri(uri);
            if (path == null) return;

            try {
                File source = new File(path);
                switch (type) {
                    case SOUNDFONT: {
                        String filename = FileUtils.getName(path);
                        File destination = new File(getComponentDir(type, activity), filename);
                        if (destination.isFile()) FileUtils.delete(destination);
                        if (FileUtils.copy(source, destination)) loadSpinner(type, spinner, parseDisplayText(type, filename), defaultItem);
                        break;
                    }
                    case ADRENOTOOLS_DRIVER: {
                        byte[] manifestData = ZipUtils.read(source, "*.json");
                        if (manifestData != null) {
                            JSONObject manifestJSONObject = new JSONObject(new String(manifestData));
                            String filename = manifestJSONObject.optString("name", manifestJSONObject.optString("libraryName", ""));
                            File destination = new File(getComponentDir(type, activity), filename);
                            if (destination.isDirectory()) FileUtils.delete(destination);
                            destination.mkdirs();
                            if (ZipUtils.extract(source, destination)) loadSpinner(type, spinner, filename, defaultItem);
                        }
                        break;
                    }
                    default: {
                        TarCompressorUtils.Type compressedType = TarCompressorUtils.Type.ZSTD;
                        byte[] manifestData = TarCompressorUtils.read(compressedType, source, "*.json");
                        if (manifestData == null) manifestData = TarCompressorUtils.read(compressedType = TarCompressorUtils.Type.XZ, source, "*.json");
                        if (manifestData != null) {
                            JSONObject manifestJSONObject = new JSONObject(new String(manifestData));
                            String contentType = manifestJSONObject.optString("type", "").toUpperCase(Locale.ENGLISH);
                            String identifier = StringUtils.parseIdentifier(manifestJSONObject.optString("versionName", ""));
                            JSONArray filesJSONArray = manifestJSONObject.optJSONArray("files");

                            if (contentType.equals(type.name()) && !identifier.isEmpty() && filesJSONArray != null) {
                                installFromPackagedFile(activity, compressedType, type, source, identifier, filesJSONArray);
                                loadSpinner(type, spinner, identifier, defaultItem);
                            }
                        }
                        break;
                    }
                }
            }
            catch (JSONException e) {}
        });

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        activity.startActivityForResult(intent, MainActivity.OPEN_FILE_REQUEST_CODE);
    }

    private static void showDownloadableListDialog(Type type, final Spinner spinner, final String defaultItem) {
        final Activity activity = (Activity)spinner.getContext();
        if (!type.isDownloadEnabled()
                || COMPONENT_MANIFEST_PUBLIC_KEY_B64.trim().isEmpty()) {
            // Fail closed: no own signed hosting yet, so nothing to offer.
            AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
            return;
        }
        final PreloaderDialog preloaderDialog = new PreloaderDialog(activity);
        preloaderDialog.show(R.string.loading);
        HttpUtils.download(COMPONENT_RELEASE_BASE_URL+"manifest.json", (manifestJson) -> {
            if (manifestJson == null) {
                activity.runOnUiThread(() -> {
                    preloaderDialog.close();
                    AppUtils.showToast(activity, R.string.a_network_error_occurred);
                });
                return;
            }
            HttpUtils.download(COMPONENT_RELEASE_BASE_URL+"manifest.json.sig", (signature) -> activity.runOnUiThread(() -> {
                preloaderDialog.close();
                java.util.List<ComponentManifest.Entry> offered = new ArrayList<>();
                try {
                    // Verify-before-parse happens inside parseVerified; an
                    // unsigned/tampered manifest offers nothing at all.
                    for (ComponentManifest.Entry entry : ComponentManifest.parseVerified(
                            manifestJson, signature, COMPONENT_MANIFEST_PUBLIC_KEY_B64)) {
                        if (entry.type.equals(type.lowerName())
                                && !DROPPED_COMPONENT_FILENAMES.contains(entry.filename)) {
                            offered.add(entry);
                        }
                    }
                }
                catch (ComponentManifest.VerificationException e) {
                    AppUtils.showToast(activity, R.string.component_verification_failed);
                    return;
                }
                if (offered.isEmpty()) {
                    AppUtils.showToast(activity, R.string.there_are_no_items_to_download);
                    return;
                }
                final String[] items = new String[offered.size()];
                for (int i = 0; i < items.length; i++) {
                    items[i] = type.title()+" "+parseDisplayText(type, offered.get(i).filename);
                }
                ContentDialog.showSelectionList(activity, R.string.install_component, items, false, (positions) -> {
                    if (!positions.isEmpty()) downloadComponentFile(type, offered.get(positions.get(0)), spinner, defaultItem);
                });
            }));
        });
    }

    public static void initViews(final Type type, View toolbox, final Spinner spinner, final String selectedItem, final String defaultItem) {
        final Context context = spinner.getContext();
        toolbox.findViewWithTag("install").setOnClickListener((v) -> {
            InstallMode installMode = type.getInstallMode();
            switch (installMode) {
                case DOWNLOAD:
                    showDownloadableListDialog(type, spinner, defaultItem);
                    break;
                case FILE:
                    openFileForInstall((MainActivity)context, type, spinner, defaultItem);
                    break;
                case BOTH:
                    PopupMenu popupMenu = new PopupMenu(context, v);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) popupMenu.setForceShowIcon(true);
                    popupMenu.inflate(R.menu.open_file_popup_menu);
                    popupMenu.setOnMenuItemClickListener((menuItem) -> {
                        int itemId = menuItem.getItemId();
                        if (itemId == R.id.menu_item_open_file) {
                            openFileForInstall((MainActivity)context, type, spinner, defaultItem);
                        }
                        else if (itemId == R.id.menu_item_download_file) {
                            showDownloadableListDialog(type, spinner, defaultItem);
                        }
                        return true;
                    });
                    popupMenu.show();
                    break;
            }
        });

        toolbox.findViewWithTag("remove").setOnClickListener((v) -> {
            String identifier = spinner.getSelectedItem().toString();

            if (isBuiltinComponent(type, identifier)) {
                AppUtils.showToast(context, R.string.you_cannot_remove_this_component_version);
                return;
            }

            File source = type.getSource(context, identifier);
            if (source.exists()) {
                ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_component_version, () -> {
                    FileUtils.delete(source);
                    loadSpinner(type, spinner, selectedItem, defaultItem);
                });
            }
        });

        loadSpinner(type, spinner, selectedItem, defaultItem);
    }

    private static void loadSpinner(Type type, Spinner spinner, String selectedItem, String defaultItem) {
        ArrayList<String> items = getBuiltinComponentNames(type);
        items.addAll(getInstalledComponentNames(type, spinner.getContext()));

        if (type.isVersioned()) {
            items.sort((o1, o2) -> Integer.compare(GPUHelper.vkMakeVersion(o1), GPUHelper.vkMakeVersion(o2)));
        }

        spinner.setAdapter(new ArrayAdapter<>(spinner.getContext(), android.R.layout.simple_spinner_dropdown_item, items));

        if (selectedItem == null || selectedItem.isEmpty() || !AppUtils.setSpinnerSelectionFromValue(spinner, selectedItem)) {
            AppUtils.setSpinnerSelectionFromValue(spinner, defaultItem);
        }
    }
}