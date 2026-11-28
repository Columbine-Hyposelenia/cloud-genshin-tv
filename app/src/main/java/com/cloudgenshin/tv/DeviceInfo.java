package com.cloudgenshin.tv;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.app.UiModeManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Process;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.WindowManager;

import java.io.FileInputStream;
import java.util.List;

public final class DeviceInfo {
    private DeviceInfo() {
    }

    public static String build(Context context, boolean sessionOpen, int keyboardCount) {
        StringBuilder out = new StringBuilder();
        try {
            buildBody(context, out, sessionOpen, keyboardCount);
        } catch (Throwable t) {
            out.append("\n[report partial] ").append(t.getClass().getName())
                    .append(": ").append(t.getMessage()).append('\n');
        }
        return out.toString();
    }

    private static void buildBody(Context context, StringBuilder out, boolean sessionOpen,
            int keyboardCount) {
        GpuInfo gpu = GpuInfo.collect();
        InputLogger logger = InputLogger.get();

        header(out, "SELF TEST");
        line(out, "session open", String.valueOf(sessionOpen));
        line(out, "keyboard devices", String.valueOf(keyboardCount));
        line(out, "pc physical devices", String.valueOf(InputDevices.pcPhysicalCount()));
        if (logger != null) {
            line(out, "event count", String.valueOf(logger.eventCount()));
            line(out, "archive files", logger.archiveSummary());
            line(out, "live file bytes", String.valueOf(logger.liveBytes()));
            line(out, "motion sampling", logger.motionStats());
            line(out, "buttons still held", logger.buttonSnapshot());
        }
        if (context instanceof Activity) {
            Activity activity = (Activity) context;
            line(out, "window focus", String.valueOf(activity.hasWindowFocus()));
            line(out, "activity finishing", String.valueOf(activity.isFinishing()));
        }

        header(out, "APPLICATION");
        line(out, "version", version(context));
        line(out, "data directory", context.getApplicationInfo().dataDir);

        header(out, "DISPLAY");
        display(context, out);

        header(out, "UI MODE");
        uiMode(context, out);

        header(out, "BOOT / PROCESS");
        wrap(out, DiagnosticState.bootSnapshot(context));

        header(out, "NETWORK");
        wrap(out, DiagnosticState.networkSnapshot(context));

        header(out, "EXTENSION");
        line(out, "loaded", String.valueOf(DisplayFix.extensionLoaded()));
        line(out, "port connected", String.valueOf(DisplayFix.portConnected()));
        line(out, "probe present", String.valueOf(DisplayFix.probePresent()));
        line(out, "probe frames", String.valueOf(DisplayFix.probeFrames()));
        line(out, "probe lastEventAt", String.valueOf(DisplayFix.probeLastEventAt()));
        line(out, "probe url", DisplayFix.probeUrl());
        line(out, "probe motion", DisplayFix.probeMotion());
        line(out, "probe media", DisplayFix.probeMedia());
        line(out, "reveal mode", String.valueOf(DisplayFix.revealMode()));

        header(out, "MEMORY");
        memory(context, out);

        header(out, "PROCESS SNAPSHOT");
        wrap(out, processSnapshot(context));

        header(out, "GPU / GL");
        if (gpu != null) {
            line(out, "vendor", gpu.vendor);
            line(out, "renderer", gpu.renderer);
            line(out, "version", gpu.version);
        } else {
            line(out, "gpu", "unavailable");
        }

        header(out, "INPUT DEVICES");
        inputDevices(out);

        header(out, "EVENT ARCHIVE");
        if (logger != null) {
            wrap(out, logger.archiveSummary());
        } else {
            wrap(out, "(logger unavailable)");
        }
    }

    private static void inputDevices(StringBuilder out) {
        int[] ids = InputDevice.getDeviceIds();
        if (ids == null || ids.length == 0) {
            wrap(out, "none");
            return;
        }
        for (int id : ids) {
            InputDevice device = null;
            try {
                device = InputDevice.getDevice(id);
            } catch (Exception ignored) {
            }
            if (device == null) {
                continue;
            }
            StringBuilder entry = new StringBuilder();
            entry.append("id=").append(id)
                    .append(" name=\"").append(device.getName()).append('"')
                    .append(" descriptor=\"").append(device.getDescriptor()).append('"')
                    .append(" sources=0x").append(Integer.toHexString(device.getSources()))
                    .append(" vendor=").append(device.getVendorId())
                    .append(" product=").append(device.getProductId())
                    .append(" controller=").append(device.getControllerNumber())
                    .append(" keyboardType=").append(device.getKeyboardType())
                    .append(" virtual=").append(device.isVirtual())
                    .append(" class=").append(InputDevices.classify(id, device.getSources()))
                    .append(" vscrollRange=")
                    .append(device.getMotionRange(MotionEvent.AXIS_VSCROLL,
                            InputDevice.SOURCE_MOUSE) != null);
            wrap(out, entry.toString());
        }
    }

    private static void uiMode(Context context, StringBuilder out) {
        Configuration configuration = context.getResources().getConfiguration();
        int type = configuration.uiMode & Configuration.UI_MODE_TYPE_MASK;
        line(out, "uiMode raw", "0x" + Integer.toHexString(configuration.uiMode));
        line(out, "type", String.valueOf(type));
        line(out, "television", String.valueOf(type == Configuration.UI_MODE_TYPE_TELEVISION));
        Object uiManager = context.getSystemService(Context.UI_MODE_SERVICE);
        if (uiManager instanceof UiModeManager) {
            int managerType = ((UiModeManager) uiManager).getCurrentModeType();
            line(out, "managerType", managerType + " (" + uiModeName(managerType) + ")");
        }
        line(out, "night", String.valueOf(
                (configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES));
        PackageManager manager = context.getPackageManager();
        line(out, "feature television", String.valueOf(
                manager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)));
        line(out, "feature leanback", String.valueOf(
                manager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)));
    }

    private static String uiModeName(int type) {
        switch (type) {
            case Configuration.UI_MODE_TYPE_NORMAL:
                return "NORMAL";
            case Configuration.UI_MODE_TYPE_DESK:
                return "DESK";
            case Configuration.UI_MODE_TYPE_CAR:
                return "CAR";
            case Configuration.UI_MODE_TYPE_TELEVISION:
                return "TELEVISION";
            case Configuration.UI_MODE_TYPE_APPLIANCE:
                return "APPLIANCE";
            case Configuration.UI_MODE_TYPE_WATCH:
                return "WATCH";
            case Configuration.UI_MODE_TYPE_VR_HEADSET:
                return "VR_HEADSET";
            default:
                return "UNKNOWN(" + type + ')';
        }
    }

    private static void display(Context context, StringBuilder out) {
        try {
            WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            android.view.Display display = manager.getDefaultDisplay();
            android.graphics.Point size = new android.graphics.Point();
            display.getRealSize(size);
            DisplayMetrics metrics = new DisplayMetrics();
            display.getRealMetrics(metrics);
            line(out, "real size", size.x + " x " + size.y);
            line(out, "density", String.valueOf(metrics.density));
            line(out, "densityDpi", String.valueOf(metrics.densityDpi));
            line(out, "refresh rate", String.valueOf(display.getRefreshRate()) + " Hz");
            line(out, "rotation", String.valueOf(display.getRotation()));
        } catch (Exception e) {
            line(out, "display", "unavailable");
        }
    }

    private static void memory(Context context, StringBuilder out) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(memory);
            line(out, "total", mb(memory.totalMem));
            line(out, "available", mb(memory.availMem));
            line(out, "threshold", mb(memory.threshold));
            line(out, "low memory", String.valueOf(memory.lowMemory));
        } catch (Exception e) {
        }
        Runtime runtime = Runtime.getRuntime();
        line(out, "jvm max", mb((long) runtime.maxMemory()));
        line(out, "jvm total", mb(runtime.totalMemory()));
        line(out, "jvm free", mb(runtime.freeMemory()));
    }

    public static String processSnapshot(Context context) {
        StringBuilder out = new StringBuilder();
        int selfPid = Process.myPid();
        out.append("selfPid=").append(selfPid)
                .append(" selfOomAdj=").append(readProcNumber(selfPid, "oom_adj"))
                .append(" selfOomScoreAdj=").append(readProcNumber(selfPid, "oom_score_adj"));
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(
                    Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(memory);
            out.append(" availMb=").append(memory.availMem / 1024L / 1024L)
                    .append(" lowMemory=").append(memory.lowMemory ? 1 : 0);
            List<ActivityManager.RunningAppProcessInfo> processes =
                    manager.getRunningAppProcesses();
            if (processes != null) {
                String prefix = context.getPackageName() + ':';
                for (ActivityManager.RunningAppProcessInfo info : processes) {
                    if (info.processName == null) {
                        continue;
                    }
                    if (!info.processName.equals(context.getPackageName())
                            && !info.processName.startsWith(prefix)) {
                        continue;
                    }
                    out.append(" proc=").append(info.processName)
                            .append("[pid=").append(info.pid)
                            .append(" importance=").append(info.importance)
                            .append(" lru=").append(info.lru)
                            .append(" oomAdj=").append(readProcNumber(info.pid, "oom_adj"))
                            .append(" oomScoreAdj=")
                            .append(readProcNumber(info.pid, "oom_score_adj"))
                            .append(']');
                }
            }
        } catch (Throwable t) {
            out.append(" error=").append(t.getClass().getName());
        }
        return out.toString();
    }

    private static String readProcNumber(int pid, String name) {
        FileInputStream in = null;
        try {
            in = new FileInputStream("/proc/" + pid + '/' + name);
            byte[] data = new byte[32];
            int count = in.read(data);
            if (count <= 0) {
                return "?";
            }
            return new String(data, 0, count, "US-ASCII").trim();
        } catch (Throwable t) {
            return "?";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String mb(long bytes) {
        return (bytes / 1024L / 1024L) + " MB";
    }

    private static String version(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(),
                    0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static void header(StringBuilder out, String title) {
        out.append('\n').append(title).append('\n');
    }

    private static void line(StringBuilder out, String key, String value) {
        wrap(out, key + ": " + value);
    }

    private static void wrap(StringBuilder out, String text) {
        out.append(text).append('\n');
    }
}
