package com.cloudgenshin.tv;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Process;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;

public final class DiagnosticState {
    private static final String MARKER_NAME = ".boot-marker";

    private DiagnosticState() {
    }

    public static String bootRecord(Context context) {
        String current = currentBootSnapshot();
        String previous = readMarker(context);
        String comparison = compareBoot(previous, current);
        writeMarker(context, current);
        return current + ' ' + comparison + " persistedPrevious=" + (previous != null ? 1 : 0);
    }

    public static String bootSnapshot(Context context) {
        String previous = readMarker(context);
        return currentBootSnapshot() + ' ' + compareBoot(previous, currentBootSnapshot())
                + " persistedPrevious=" + (previous != null ? 1 : 0);
    }

    public static String networkSnapshot(Context context) {
        StringBuilder out = new StringBuilder();
        out.append("active=");
        ConnectivityManager manager = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo active = null;
        if (manager != null) {
            try {
                active = manager.getActiveNetworkInfo();
            } catch (Throwable ignored) {
            }
        }
        if (active == null) {
            out.append("0");
        } else {
            out.append(active.isConnectedOrConnecting() ? 1 : 0)
                    .append(" type=").append(active.getTypeName())
                    .append(" subtype=").append(active.getSubtypeName())
                    .append(" state=").append(active.getState())
                    .append(" detailed=").append(active.getDetailedState())
                    .append(" failover=").append(active.isFailover() ? 1 : 0)
                    .append(" extra=").append(safe(active.getExtraInfo()));
        }

        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        if (wifi != null) {
            try {
                out.append(" wifiEnabled=").append(wifi.isWifiEnabled() ? 1 : 0)
                        .append(" wifiState=").append(wifiStateName(wifi.getWifiState()));
                WifiInfo info = wifi.getConnectionInfo();
                if (info != null) {
                    out.append(" ssid=").append(safe(info.getSSID()))
                            .append(" rssi=").append(info.getRssi())
                            .append(" linkSpeed=").append(info.getLinkSpeed())
                            .append(" ip=").append(formatIp(info.getIpAddress()));
                }
            } catch (Throwable t) {
                out.append(" wifiError=").append(t.getClass().getSimpleName());
            }
        } else {
            out.append(" wifiManager=0");
        }
        return out.toString();
    }

    public static String errorLabel(int code) {
        switch (code) {
            case 17:
                return "ERROR_UNKNOWN";
            case 34:
                return "ERROR_SECURITY_SSL";
            case 50:
                return "ERROR_SECURITY_BAD_CERT";
            case 35:
                return "ERROR_NET_INTERRUPT";
            case 51:
                return "ERROR_NET_TIMEOUT";
            case 67:
                return "ERROR_CONNECTION_REFUSED";
            case 83:
                return "ERROR_UNKNOWN_SOCKET_TYPE";
            case 99:
                return "ERROR_REDIRECT_LOOP";
            case 115:
                return "ERROR_OFFLINE";
            case 131:
                return "ERROR_PORT_BLOCKED";
            case 147:
                return "ERROR_NET_RESET";
            case 163:
                return "ERROR_HTTPS_ONLY";
            case 179:
                return "ERROR_BAD_HSTS_CERT";
            case 36:
                return "ERROR_UNSAFE_CONTENT_TYPE";
            case 52:
                return "ERROR_CORRUPTED_CONTENT";
            case 68:
                return "ERROR_CONTENT_CRASHED";
            case 84:
                return "ERROR_INVALID_CONTENT_ENCODING";
            case 37:
                return "ERROR_UNKNOWN_HOST";
            case 53:
                return "ERROR_MALFORMED_URI";
            case 69:
                return "ERROR_UNKNOWN_PROTOCOL";
            case 85:
                return "ERROR_FILE_NOT_FOUND";
            case 101:
                return "ERROR_FILE_ACCESS_DENIED";
            case 117:
                return "ERROR_DATA_URI_TOO_LONG";
            case 38:
                return "ERROR_PROXY_CONNECTION_REFUSED";
            case 54:
                return "ERROR_UNKNOWN_PROXY_HOST";
            case 39:
                return "ERROR_SAFEBROWSING_MALWARE_URI";
            case 55:
                return "ERROR_SAFEBROWSING_UNWANTED_URI";
            case 71:
                return "ERROR_SAFEBROWSING_HARMFUL_URI";
            case 87:
                return "ERROR_SAFEBROWSING_PHISHING_URI";
            default:
                return "UNKNOWN(" + code + ")";
        }
    }

    private static String currentBootSnapshot() {
        String bootId = readProcFirstToken("/proc/sys/kernel/random/boot_id");
        String uptime = readProcFirstToken("/proc/uptime");
        return "bootId=" + safe(bootId)
                + " procUptimeSec=" + safe(uptime)
                + " elapsedRealtime=" + SystemClock.elapsedRealtime()
                + " uptimeMillis=" + SystemClock.uptimeMillis()
                + " currentTime=" + System.currentTimeMillis()
                + " pid=" + Process.myPid()
                + " procStartTick=" + procStartTick();
    }

    private static String compareBoot(String previous, String current) {
        if (previous == null) {
            return "bootRecord=first bootIdChanged=0 uptimeReset=0 processChanged=1";
        }
        Properties old = parse(previous);
        Properties now = parse(current);
        String oldId = old.getProperty("bootId", "");
        String nowId = now.getProperty("bootId", "");
        String oldUptime = old.getProperty("procUptimeSec", "");
        String nowUptime = now.getProperty("procUptimeSec", "");
        String oldPid = old.getProperty("pid", "");
        String nowPid = now.getProperty("pid", "");
        boolean bootIdChanged = !oldId.equals(nowId) && oldId.length() > 0 && nowId.length() > 0;
        boolean uptimeReset = parseDouble(nowUptime) < parseDouble(oldUptime) - 1.0;
        boolean processChanged = !oldPid.equals(nowPid);
        return "bootRecord=restart bootIdChanged=" + (bootIdChanged ? 1 : 0)
                + " uptimeReset=" + (uptimeReset ? 1 : 0)
                + " processChanged=" + (processChanged ? 1 : 0);
    }

    private static Properties parse(String text) {
        Properties properties = new Properties();
        if (text == null) {
            return properties;
        }
        for (String part : text.split("\\s+")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                properties.setProperty(part.substring(0, eq), part.substring(eq + 1));
            }
        }
        return properties;
    }

    private static double parseDouble(String value) {
        try {
            return Double.parseDouble(value);
        } catch (Throwable t) {
            return Double.MAX_VALUE;
        }
    }

    private static String procStartTick() {
        String stat = readProcAll("/proc/self/stat");
        if (stat == null) {
            return "?";
        }
        int close = stat.lastIndexOf(')');
        if (close < 0) {
            return "?";
        }
        String[] fields = stat.substring(close + 1).trim().split("\\s+");
        if (fields.length > 19) {
            return fields[19];
        }
        return "?";
    }

    private static String readMarker(Context context) {
        File file = new File(context.getFilesDir(), MARKER_NAME);
        if (!file.exists()) {
            return null;
        }
        return readProcAll(file.getAbsolutePath());
    }

    private static void writeMarker(Context context, String value) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(new File(context.getFilesDir(), MARKER_NAME));
            out.write(value.getBytes("UTF-8"));
        } catch (Throwable ignored) {
        } finally {
            close(out);
        }
    }

    private static String readProcFirstToken(String path) {
        String all = readProcAll(path);
        if (all == null) {
            return "?";
        }
        return all.trim().split("\\s+")[0];
    }

    private static String readProcAll(String path) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            byte[] data = new byte[512];
            int count = in.read(data);
            if (count <= 0) {
                return null;
            }
            return new String(data, 0, count, "US-ASCII").trim();
        } catch (Throwable ignored) {
            return null;
        } finally {
            close(in);
        }
    }

    private static void close(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String wifiStateName(int state) {
        switch (state) {
            case WifiManager.WIFI_STATE_ENABLED:
                return "ENABLED";
            case WifiManager.WIFI_STATE_DISABLED:
                return "DISABLED";
            case WifiManager.WIFI_STATE_ENABLING:
                return "ENABLING";
            case WifiManager.WIFI_STATE_DISABLING:
                return "DISABLING";
            case WifiManager.WIFI_STATE_UNKNOWN:
                return "UNKNOWN";
            default:
                return "A" + state;
        }
    }

    private static String formatIp(int address) {
        if (address == 0) {
            return "0.0.0.0";
        }
        return (address & 0xff) + "." + ((address >> 8) & 0xff) + "."
                + ((address >> 16) & 0xff) + "." + ((address >> 24) & 0xff);
    }

    private static String safe(String value) {
        return value == null ? "?" : value.replace('\n', ' ').replace('\r', ' ');
    }
}
