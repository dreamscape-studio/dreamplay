package com.winlator.xenvironment;

import android.content.Context;
import android.util.Log;

import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.SettingsFragment;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.core.AppUtils;
import com.winlator.core.DownloadProgressDialog;
import com.winlator.core.FileUtils;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.WineInfo;

import java.io.File;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public abstract class RootFSInstaller {
    public static final byte LATEST_VERSION = 23; // TODO increment it on rootfs update
    public static final byte UPDATE_WINEPREFIX_VERSION = 16; // set it if main wine version change
    public static final String FILENAME = "rootfs.tzst";

    private static void resetContainerRFSVersions(Context context) {
        ContainerManager manager = new ContainerManager(context);
        for (Container container : manager.getContainers()) {
            String rfsVersion = container.getExtra("rfsVersion");
            String wineVersion = container.getWineVersion();
            if (!rfsVersion.isEmpty() && WineInfo.isMainWineVersion(wineVersion) && Short.parseShort(rfsVersion) <= UPDATE_WINEPREFIX_VERSION) {
                container.putExtra("wineprefixNeedsUpdate", "t");
            }

            container.putExtra("rfsVersion", null);
            container.saveData();
        }
    }

    public static void install(final MainActivity activity) {
        AppUtils.keepScreenOn(activity);
        RootFS rootFS = RootFS.find(activity);
        final File rootDir = rootFS.getRootDir();

        SettingsFragment.resetPreferenceVersions(activity);

        final DownloadProgressDialog dialog = new DownloadProgressDialog(activity);
        dialog.show(R.string.installing_system_files);
        Executors.newSingleThreadExecutor().execute(() -> {
            // PP2 fail-closed: never extract over, or mark
            // current, a rootfs that could not be cleared; stale
            // files would mix into the new rootfs silently.
            if (!clearRootDir(rootDir)) {
                Log.e("RootFSInstaller", "PP2: rootfs clear failed, install aborted");
                AppUtils.showToast(activity, R.string.unable_to_install_system_files);
                dialog.closeOnUiThread();
                return;
            }
            final long contentLength = TarCompressorUtils.getContentLength(TarCompressorUtils.Type.ZSTD, activity, FILENAME, rootDir);
            AtomicLong totalSizeRef = new AtomicLong();

            boolean success = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, FILENAME, rootDir, (file, size) -> {
                if (size > 0) {
                    long totalSize = totalSizeRef.addAndGet(size);
                    final int progress = (int)(((float)totalSize / contentLength) * 100);
                    activity.runOnUiThread(() -> dialog.setProgress(progress));
                }
                return file;
            });

            if (success) {
                rootFS.createRFSVersionFile(LATEST_VERSION);
                resetContainerRFSVersions(activity);
            }
            else AppUtils.showToast(activity, R.string.unable_to_install_system_files);

            dialog.closeOnUiThread();
        });
    }

    public static void installIfNeeded(final MainActivity activity) {
        RootFS rootFS = RootFS.find(activity);
        if (!rootFS.isValid() || rootFS.getVersion() < LATEST_VERSION) install(activity);
    }

    // PP2 (patch 07): checked delete, mirroring WineInstaller
    // deleteChecked (patch 06). Absent (and not a broken symlink)
    // is success: FileUtils.delete returns false for an absent
    // file, so consuming its return directly would fail every
    // first install. The result is verified gone, never assumed
    // from the return value alone; failure is logged by path.
    private static boolean deleteChecked(File file) {
        if (file == null) return false;
        if (!file.exists() && !FileUtils.isSymlink(file)) return true;
        boolean deleted = FileUtils.delete(file);
        boolean gone = !file.exists() && !FileUtils.isSymlink(file);
        if (!deleted || !gone) {
            Log.e("RootFSInstaller", "PP2: delete failed for "+file.getPath());
            return false;
        }
        return true;
    }

    private static boolean clearOptDir(File optDir) {
        File[] files = optDir.listFiles();
        if (files == null) return !optDir.exists() && !FileUtils.isSymlink(optDir);
        boolean cleared = true;
        for (File file : files) {
            if (file.getName().equals("installed-wine")) continue;
            deleteChecked(file);
            cleared = cleared;
        }
        return cleared;
    }

    private static boolean clearRootDir(File rootDir) {
        if (rootDir.isDirectory()) {
            File[] files = rootDir.listFiles();
            if (files == null) return false;
            boolean cleared = true;
            for (File file : files) {
                if (file.isDirectory()) {
                    String name = file.getName();
                    if (name.equals("home") || name.equals("opt")) {
                        if (name.equals("opt")) cleared = clearOptDir(file) && cleared;
                        continue;
                    }
                }
                cleared = deleteChecked(file) && cleared;
            }
            return cleared;
        }
        else {
            rootDir.mkdirs();
            return rootDir.isDirectory();
        }
    }

}
