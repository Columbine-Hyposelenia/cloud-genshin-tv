package com.cloudgenshin.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.WebExtension;

import java.util.concurrent.CopyOnWriteArrayList;

public final class DisplayFix {
    public static final int REVEAL_COUNT = 2;

    private static final String EXT_ID = "displayfix@cloudgenshin.tv";
    private static final String NATIVE_APP = "displayfix";
    private static final String EXT_URI = "resource://android/assets/displayfix/";
    private static final String PREFS_NAME = "display_fix";
    private static final String KEY_REVEAL = "reveal";

    private static volatile int sRevealMode;
    private static volatile boolean sExtensionLoaded;
    private static volatile boolean sPortConnected;
    private static volatile boolean sProbePresent;
    private static volatile int sProbeFrames;
    private static volatile long sProbeLastEventAt;
    private static volatile String sProbeUrl = "";
    private static volatile String sProbeMotion = "";
    private static volatile String sProbeMedia = "";

    private final GeckoRuntime mRuntime;
    private final CopyOnWriteArrayList<WebExtension.Port> mPorts =
            new CopyOnWriteArrayList<WebExtension.Port>();
    private WebExtension mExtension;

    private final WebExtension.MessageDelegate mMessageDelegate =
            new WebExtension.MessageDelegate() {
                @Override
                public void onConnect(final WebExtension.Port port) {
                    mPorts.addIfAbsent(port);
                    sPortConnected = true;
                    port.setDelegate(new WebExtension.PortDelegate() {
                        @Override
                        public void onPortMessage(final Object message,
                                final WebExtension.Port from) {
                            handleMessage(message);
                        }

                        @Override
                        public void onDisconnect(final WebExtension.Port disconnected) {
                            mPorts.remove(disconnected);
                            sPortConnected = !mPorts.isEmpty();
                            if (!sPortConnected) {
                                resetProbeState();
                            }
                        }
                    });
                    broadcastState(port);
                }
            };

    public DisplayFix(GeckoRuntime runtime, Context context) {
        mRuntime = runtime;
        SharedPreferences prefs =
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sRevealMode = clamp(prefs.getInt(KEY_REVEAL, 0), REVEAL_COUNT);
    }

    public void start(final Runnable onReady) {
        mRuntime.getWebExtensionController()
                .ensureBuiltIn(EXT_URI, EXT_ID)
                .accept(extension -> {
                    sExtensionLoaded = true;
                    mExtension = extension;
                    extension.setMessageDelegate(mMessageDelegate, NATIVE_APP);
                    onReady.run();
                }, error -> {
                    sExtensionLoaded = false;
                    onReady.run();
                });
    }

    public void bindToSession(final GeckoSession session) {
        if (mExtension != null && session != null) {
            session.getWebExtensionController()
                    .setMessageDelegate(mExtension, mMessageDelegate, NATIVE_APP);
        }
    }

    public void cycleReveal(final Context context) {
        sRevealMode = sRevealMode + 1 >= REVEAL_COUNT ? 0 : sRevealMode + 1;
        persist(context);
        broadcastState();
    }

    private void handleMessage(final Object message) {
        try {
            if (message instanceof JSONObject) {
                JSONObject json = (JSONObject) message;
                String type = json.optString("type", "");
                if ("inputProbe".equals(type)) {
                    String payload = json.optString("payload", "");
                    updateProbeState(payload);
                    InputLogger logger = InputLogger.get();
                    if (logger != null) {
                        logger.logEvent("WEB input " + payload);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void resetProbeState() {
        sProbePresent = false;
        sProbeFrames = 0;
        sProbeLastEventAt = 0;
        sProbeUrl = "";
        sProbeMotion = "";
        sProbeMedia = "";
    }

    private void updateProbeState(final String payload) {
        try {
            JSONObject body = new JSONObject(payload);
            String summaryText = body.optString("summary", "");
            JSONObject summary = summaryText.isEmpty()
                    ? body : new JSONObject(summaryText);
            sProbePresent = summary.optInt("present", 0) == 1
                    || summary.has("counts");
            sProbeFrames = summary.optInt("frames", 0);
            sProbeLastEventAt = summary.optLong("lastEventAt", 0);
            sProbeUrl = summary.optString("url", "");
            JSONObject motion = summary.optJSONObject("motion");
            sProbeMotion = motion == null ? "" : motion.toString();
            JSONArray media = summary.optJSONArray("media");
            sProbeMedia = media == null ? "" : media.toString();
            JSONArray frames = body.optJSONArray("frames");
            if (frames != null && frames.length() > 0) {
                sProbeFrames = frames.length();
                for (int index = 0; index < frames.length(); index++) {
                    JSONObject frame = frames.optJSONObject(index);
                    if (frame != null && frame.optInt("present", 0) == 1) {
                        sProbePresent = true;
                        sProbeLastEventAt = Math.max(sProbeLastEventAt,
                                frame.optLong("lastEventAt", 0));
                        if (frame.optString("url", "").length() > 0) {
                            sProbeUrl = frame.optString("url", "");
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean extensionLoaded() {
        return sExtensionLoaded;
    }

    public static boolean portConnected() {
        return sPortConnected;
    }

    public static boolean probePresent() {
        return sProbePresent;
    }

    public static int probeFrames() {
        return sProbeFrames;
    }

    public static long probeLastEventAt() {
        return sProbeLastEventAt;
    }

    public static String probeUrl() {
        return sProbeUrl;
    }

    public static String probeMotion() {
        return sProbeMotion;
    }

    public static String probeMedia() {
        return sProbeMedia;
    }

    public static int revealMode() {
        return sRevealMode;
    }

    public static String revealLabel() {
        if (sRevealMode == 1) {
            return "底层画面：透明";
        }
        return "底层画面：遮蔽";
    }

    private void broadcastState() {
        for (WebExtension.Port port : mPorts) {
            broadcastState(port);
        }
    }

    private void broadcastState(final WebExtension.Port port) {
        try {
            JSONObject message = new JSONObject();
            message.put("filter", "");
            message.put("geometry", "");
            message.put("revealMode", sRevealMode);
            port.postMessage(message);
        } catch (Exception ignored) {
        }
    }

    private static int clamp(final int value, final int count) {
        if (value < 0) {
            return 0;
        }
        if (value >= count) {
            return count - 1;
        }
        return value;
    }

    private void persist(final Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putInt(KEY_REVEAL, sRevealMode)
                .apply();
    }
}
