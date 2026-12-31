package com.dreamscape.dreamplay;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import com.dreamscape.dreamplay.core.DeviceProfile;

/**
 * Real Android device probes feeding {@link DeviceProfile#fromProbes}.
 * Every value is measured on this device; unknowns stay unknown
 * (temperature NaN, battery -1) and are never replaced by a reference
 * profile. The OPPO A74 reference profile is used only in core tests.
 */
public final class DeviceProbe {
    private DeviceProbe() {}

    public record Reading(DeviceProfile profile, String gpuRenderer, String vulkanVersion,
                          long totalRamMb, long availableRamMb, double temperatureCelsius,
                          int batteryPercent, boolean charging, String thermalStatus,
                          String socModel, String androidRelease, int sdkInt) {}

    public static Reading read(Context context) {
        String renderer = glRenderer();
        String vulkan = vulkanVersion(context);
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        long totalMb = 0, availMb = 0;
        if (am != null) {
            am.getMemoryInfo(mi);
            totalMb = mi.totalMem / (1024 * 1024);
            availMb = mi.availMem / (1024 * 1024);
        }
        if (totalMb <= 0) totalMb = Runtime.getRuntime().maxMemory() / (1024 * 1024);

        double temp = Double.NaN;
        int battery = -1;
        boolean charging = false;
        Intent sticky = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (sticky != null) {
            int t = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (t != Integer.MIN_VALUE) temp = t / 10.0;
            int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) battery = Math.round(level * 100f / scale);
            int status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
        }

        String thermal = "unknown";
        if (Build.VERSION.SDK_INT >= 29) {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                thermal = switch (pm.getCurrentThermalStatus()) {
                    case PowerManager.THERMAL_STATUS_NONE -> "none";
                    case PowerManager.THERMAL_STATUS_LIGHT -> "light";
                    case PowerManager.THERMAL_STATUS_MODERATE -> "moderate";
                    case PowerManager.THERMAL_STATUS_SEVERE -> "severe";
                    case PowerManager.THERMAL_STATUS_CRITICAL -> "critical";
                    case PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency";
                    case PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown";
                    default -> "unknown";
                };
            }
        }

        String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE;
        DeviceProfile profile = DeviceProfile.fromProbes(
                renderer, vulkan, totalMb, temp, battery, charging);
        return new Reading(profile, renderer, vulkan, totalMb, availMb, temp,
                battery, charging, thermal, soc == null ? "" : soc,
                Build.VERSION.RELEASE, Build.VERSION.SDK_INT);
    }

    /** Vulkan hardware version feature: major in bits 22+, minor in bits 12+. */
    static String vulkanVersion(Context context) {
        PackageManager pm = context.getPackageManager();
        if (Build.VERSION.SDK_INT >= 24) {
            android.content.pm.FeatureInfo[] features = pm.getSystemAvailableFeatures();
            if (features != null) {
                for (android.content.pm.FeatureInfo f : features) {
                    if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(f.name)
                            && f.version > 0) {
                        int major = f.version >>> 22;
                        int minor = (f.version >>> 12) & 0x3FF;
                        return major + "." + minor;
                    }
                }
            }
        }
        return pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
                ? "1.0" : "";
    }

    /** GL_RENDERER via a throwaway EGL pbuffer context; "" if unavailable. */
    static String glRenderer() {
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY) return "";
        int[] version = new int[2];
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return "";
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        try {
            int[] configAttribs = {
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_NONE};
            EGLConfig[] configs = new EGLConfig[1];
            int[] num = new int[1];
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, num, 0)
                    || num[0] == 0) return "";
            int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
            context = EGL14.eglCreateContext(display, configs[0],
                    EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (context == EGL14.EGL_NO_CONTEXT) return "";
            int[] surfAttribs = {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE};
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0);
            if (surface == EGL14.EGL_NO_SURFACE) return "";
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return "";
            String renderer = GLES20.glGetString(GLES20.GL_RENDERER);
            return renderer == null ? "" : renderer;
        } catch (RuntimeException e) {
            return "";
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
        }
    }
}
