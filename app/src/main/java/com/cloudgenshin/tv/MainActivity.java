package com.cloudgenshin.tv;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.hardware.input.InputManager;
import android.net.wifi.WifiManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.StorageController;
import org.mozilla.geckoview.WebNotification;
import org.mozilla.geckoview.WebNotificationDelegate;
import org.mozilla.geckoview.WebRequestError;

import java.io.File;

public class MainActivity extends Activity {
    private static final String TARGET_URL = "https://ys.mihoyo.com/cloud/";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:144.0) Gecko/20100101 Firefox/144.0";

    private FrameLayout mRoot;
    private GeckoView mGeckoView;
    private HoleSurfaceView mHole;
    private GeckoRuntime mRuntime;
    private GeckoSession mSession;
    private VirtualMouse mVirtualMouse;
    private KeyboardRouter mKeyboardRouter;
    private ToolsMenu mToolsMenu;
    private DisplayFix mDisplayFix;
    private TextView mOverlay;
    private InputLogger mLogger;
    private LogServer mLogServer;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private int mCrashCount;
    private boolean mOverlayDismissable;
    private WifiManager.WifiLock mWifiLock;
    private boolean mWifiLockHeld;
    private InputManager mInputManager;
    private InputManager.InputDeviceListener mInputListener;
    private final Runnable mBackgroundProbe3s = new Runnable() {
        @Override
        public void run() {
            logProcess("background-3500ms");
        }
    };
    private final Runnable mBackgroundProbe10s = new Runnable() {
        @Override
        public void run() {
            logProcess("background-11000ms");
        }
    };

    private final Runnable mOverlayTimeout = new Runnable() {
        @Override
        public void run() {
            if (mOverlayDismissable) {
                mOverlayDismissable = false;
                hideStatus();
            }
        }
    };

    private final InputLogger.State mInputState = new InputLogger.State() {
        @Override
        public boolean pcMode() {
            return mKeyboardRouter != null && mKeyboardRouter.isPcMode();
        }

        @Override
        public boolean gameMode() {
            return mKeyboardRouter != null && mKeyboardRouter.isGameMode();
        }

        @Override
        public boolean menuOpen() {
            return mToolsMenu != null && mToolsMenu.isShowing();
        }

        @Override
        public boolean sessionOpen() {
            return mSession != null && mSession.isOpen();
        }
    };

    private final Object mReportLock = new Object();

    private final LogServer.Source mLogSource = new LogServer.Source() {
        @Override
        public String report() {
            return runOnMainSync(new java.util.concurrent.Callable<String>() {
                @Override
                public String call() {
                    return buildReport();
                }
            });
        }

        @Override
        public String events() {
            return runOnMainSync(new java.util.concurrent.Callable<String>() {
                @Override
                public String call() {
                    return readEvents();
                }
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mLogger = InputLogger.attach(this);
        mLogger.logEvent("APP onCreate savedInstanceState=" + (savedInstanceState != null ? 1 : 0));
        mLogger.logEvent("BOOT " + DiagnosticState.bootRecord(this));
        mLogger.logEvent("NETWORK onCreate " + DiagnosticState.networkSnapshot(this));
        mLogServer = LogServer.get(mLogSource);

        WifiManager wifiManager = (WifiManager) getSystemService(WIFI_SERVICE);
        if (wifiManager != null) {
            mWifiLock = wifiManager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF, "cloudgenshin-wifi");
            mWifiLock.setReferenceCounted(false);
        }

        mRoot = new FrameLayout(this);
        mRoot.setBackgroundColor(Color.BLACK);
        setContentView(mRoot);

        buildEngine();
        buildOverlay();
        buildInput();
        startService(new Intent(this, KeepAliveService.class));
        showStatus("正在打开云·原神…");
    }

    @Override
    protected void onStart() {
        super.onStart();
        mHandler.removeCallbacks(mBackgroundProbe3s);
        mHandler.removeCallbacks(mBackgroundProbe10s);
        if (mSession != null) {
            mSession.setActive(true);
        }
        logEvent("LIFECYCLE onStart " + focusSnapshot());
        logProcess("foreground");
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mSession != null) {
            mSession.setActive(false);
        }
        logEvent("LIFECYCLE onStop " + focusSnapshot());
        logProcess("background");
        mHandler.postDelayed(mBackgroundProbe3s, 3500L);
        mHandler.postDelayed(mBackgroundProbe10s, 11000L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        acquireWifiLock();
        logEvent("LIFECYCLE onResume " + focusSnapshot());
    }

    @Override
    protected void onPause() {
        logEvent("LIFECYCLE onPause " + focusSnapshot());
        releaseWifiLock();
        super.onPause();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        logEvent("MEMORY onTrimMemory level=" + level);
        logProcess("trim-" + level);
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        logEvent("MEMORY onLowMemory");
        logProcess("low-memory");
    }

    @Override
    protected void onDestroy() {
        logEvent("LIFECYCLE onDestroy");
        try {
            if (mInputManager != null && mInputListener != null) {
                mInputManager.unregisterInputDeviceListener(mInputListener);
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private void acquireWifiLock() {
        if (mWifiLock != null && !mWifiLockHeld) {
            mWifiLock.acquire();
            mWifiLockHeld = true;
        }
    }

    private void releaseWifiLock() {
        if (mWifiLock != null && mWifiLockHeld) {
            mWifiLock.release();
            mWifiLockHeld = false;
        }
    }

    private void buildEngine() {
        GeckoRuntimeSettings runtimeSettings = new GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)
                .webFontsEnabled(true)
                .aboutConfigEnabled(true)
                .consoleOutput(false)
                .debugLogging(false)
                .contentBlocking(new ContentBlocking.Settings.Builder()
                        .antiTracking(ContentBlocking.AntiTracking.NONE)
                        .safeBrowsing(ContentBlocking.SafeBrowsing.NONE)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                        .build())
                .configFilePath(EnginePrefs.prepare(this))
                .build();

        mRuntime = GeckoRuntime.create(this, runtimeSettings);
        mRuntime.setWebNotificationDelegate(new WebNotificationDelegate() {
            @Override
            public void onShowNotification(WebNotification notification) {
            }

            @Override
            public void onCloseNotification(WebNotification notification) {
                notification.dismiss();
            }
        });

        mGeckoView = new GeckoView(this);
        mGeckoView.setFocusable(true);
        mGeckoView.setFocusableInTouchMode(true);
        mGeckoView.setOnGenericMotionListener(new View.OnGenericMotionListener() {
            @Override
            public boolean onGenericMotion(View view, MotionEvent event) {
                if (mLogger != null) {
                    mLogger.logMotion(event, mInputState, "gecko-generic");
                }
                return false;
            }
        });
        mGeckoView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                if (mLogger != null) {
                    mLogger.logMotion(event, mInputState, "gecko-touch");
                }
                return false;
            }
        });
        mGeckoView.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        mGeckoView.coverUntilFirstPaint(Color.BLACK);
        mRoot.addView(mGeckoView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mHole = new HoleSurfaceView(this);
        mRoot.addView(mHole, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mDisplayFix = new DisplayFix(mRuntime, this);
        mDisplayFix.start(() -> runOnUiThread(this::launchSession));
    }

    private void launchSession() {
        if (mSession != null) {
            return;
        }
        GeckoSessionSettings sessionSettings = new GeckoSessionSettings.Builder()
                .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
                .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
                .displayMode(GeckoSessionSettings.DISPLAY_MODE_BROWSER)
                .userAgentOverride(DESKTOP_UA)
                .allowJavascript(true)
                .usePrivateMode(false)
                .build();

        mSession = new GeckoSession(sessionSettings);
        attachDelegates();
        mGeckoView.setSession(mSession);
        if (!mSession.isOpen()) {
            mSession.open(mRuntime);
        }
        mDisplayFix.bindToSession(mSession);
        mGeckoView.requestFocus();
        logEvent("SESSION launch " + focusSnapshot());
        mSession.loadUri(TARGET_URL);
    }

    private void attachDelegates() {
        mSession.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onTitleChange(GeckoSession session, String title) {
            }

            @Override
            public void onFullScreen(GeckoSession session, boolean fullScreen) {
                logEvent("SESSION fullScreen=" + (fullScreen ? 1 : 0));
                if (fullScreen) {
                    mVirtualMouse.hide();
                }
            }

            @Override
            public void onFocusRequest(GeckoSession session) {
                logEvent("SESSION domFocusRequest " + focusSnapshot());
            }

            @Override
            public void onCloseRequest(GeckoSession session) {
                logEvent("SESSION closeRequest");
                moveTaskToBack(true);
            }

            @Override
            public void onCrash(GeckoSession session) {
                logEvent("SESSION crash");
                recoverContent("网页进程崩溃，正在自动恢复…");
            }

            @Override
            public void onKill(GeckoSession session) {
                logEvent("SESSION kill");
                recoverContent("系统内存不足，网页被终止，正在恢复…");
            }
        });

        mSession.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession session, String url) {
                logEvent("PAGE start url=" + safeUri(url) + ' ' + DiagnosticState.networkSnapshot(MainActivity.this));
                showStatus("正在加载云·原神…");
            }

            @Override
            public void onPageStop(GeckoSession session, boolean success) {
                logEvent("PAGE stop success=" + (success ? 1 : 0) + ' ' + focusSnapshot()
                        + ' ' + DiagnosticState.networkSnapshot(MainActivity.this));
                if (success) {
                    hideStatus();
                }
            }

            @Override
            public void onProgressChange(GeckoSession session, int progress) {
            }
        });

        mSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public GeckoResult<String> onLoadError(GeckoSession session, String uri,
                    WebRequestError error) {
                int code = error != null ? error.code : -1;
                int category = error != null ? error.category : -1;
                String message = error != null ? error.getMessage() : "?";
                logEvent("PAGE error uri=" + safeUri(uri)
                        + " code=" + code
                        + " label=" + DiagnosticState.errorLabel(code)
                        + " category=" + category
                        + " categoryName=" + errorCategoryName(category)
                        + " message=" + safeText(message)
                        + ' ' + DiagnosticState.networkSnapshot(MainActivity.this));
                showError(uri, error);
                return null;
            }
        });
    }

    private void recoverContent(final String message) {
        mCrashCount++;
        logEvent("SESSION recover count=" + mCrashCount);
        showStatus(message);
        if (mCrashCount > 2) {
            mHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    restartApp();
                }
            }, 1500);
            return;
        }
        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mSession.isOpen()) {
                    mSession.reload();
                } else if (mRuntime != null) {
                    mSession.open(mRuntime);
                    mSession.loadUri(TARGET_URL);
                }
            }
        }, 1500);
    }

    private void buildOverlay() {
        mOverlay = new TextView(this);
        mOverlay.setGravity(Gravity.CENTER);
        mOverlay.setTextColor(Color.WHITE);
        mOverlay.setTextSize(18);
        mOverlay.setPadding(48, 36, 48, 36);
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(0xE6101826);
        drawable.setCornerRadius(18);
        mOverlay.setBackground(drawable);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER;
        mOverlay.setLayoutParams(params);
        mOverlay.setVisibility(View.GONE);
        mRoot.addView(mOverlay);
    }

    private void registerInputDeviceListener() {
        try {
            mInputManager = (InputManager) getSystemService(INPUT_SERVICE);
            if (mInputManager == null) {
                return;
            }
            mInputListener = new InputManager.InputDeviceListener() {
                @Override
                public void onInputDeviceAdded(int deviceId) {
                    if (mLogger != null) {
                        mLogger.logDeviceEvent("DEV attach", deviceId);
                    }
                }

                @Override
                public void onInputDeviceRemoved(int deviceId) {
                    if (mLogger != null) {
                        mLogger.logEvent("DEV detach id=" + deviceId);
                        mLogger.clearDeviceCache();
                    }
                }

                @Override
                public void onInputDeviceChanged(int deviceId) {
                    if (mLogger != null) {
                        mLogger.logDeviceEvent("DEV changed", deviceId);
                        mLogger.clearDeviceCache();
                    }
                }
            };
            mInputManager.registerInputDeviceListener(mInputListener, null);
        } catch (Throwable t) {
            logEvent("DEV listener unavailable " + t.getClass().getName());
        }
    }

    private void buildInput() {
        registerInputDeviceListener();
        mVirtualMouse = new VirtualMouse(mRoot, mGeckoView);
        mKeyboardRouter = new KeyboardRouter(mVirtualMouse);
        mKeyboardRouter.setPcMode(false);
        mKeyboardRouter.onMenuRequested = new Runnable() {
            @Override
            public void run() {
                mToolsMenu.show();
            }
        };
        mKeyboardRouter.onBackRequested = new Runnable() {
            @Override
            public void run() {
                logEvent("ROUTE backRequested sessionOpen="
                        + (mSession != null && mSession.isOpen() ? 1 : 0));
                if (mSession != null && mSession.isOpen()) {
                    mSession.goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        };
        mKeyboardRouter.onGameModeChanged = new Runnable() {
            @Override
            public void run() {
                logEvent("MODE game=" + (mKeyboardRouter.isGameMode() ? 1 : 0));
            }
        };
        mToolsMenu = new ToolsMenu(this, new ToolsMenu.Host() {
            @Override
            public void reloadPage() {
                if (mSession != null && mSession.isOpen()) {
                    mSession.reload();
                }
            }

            @Override
            public void clearCacheAndReload() {
                if (mRuntime != null) {
                    mRuntime.getStorageController().clearData(StorageController.ClearFlags.ALL);
                }
                if (mSession != null && mSession.isOpen()) {
                    mSession.reload();
                }
            }

            @Override
            public void restartEngine() {
                restartApp();
            }

            @Override
            public void toggleReveal() {
                mDisplayFix.cycleReveal(MainActivity.this);
                applyNativeTransparency(DisplayFix.revealMode() > 0);
            }

            @Override
            public void toggleGameMode() {
                if (mKeyboardRouter != null) {
                    mKeyboardRouter.toggleGameMode();
                }
            }

            @Override
            public String gameModeLabel() {
                return MainActivity.this.gameModeLabel();
            }

            @Override
            public void togglePcMode() {
                boolean next = !mKeyboardRouter.isPcMode();
                mKeyboardRouter.setPcMode(next);
                logEvent("MODE pc=" + (next ? 1 : 0));
            }

            @Override
            public String pcModeLabel() {
                if (mKeyboardRouter.isPcMode()) {
                    return "实体键鼠：开（纯PC）";
                }
                return "实体键鼠：关（默认）";
            }

            @Override
            public void showReport() {
                ReportScreen.show(MainActivity.this, buildReport());
            }

            @Override
            public void viewEvents() {
                ReportScreen.show(MainActivity.this, readEvents());
            }

            @Override
            public String toggleLogServerLabel() {
                return logServerLabel();
            }

            @Override
            public String toggleLogServer() {
                if (mLogServer.isRunning()) {
                    mLogServer.stop();
                } else {
                    mLogServer.start();
                }
                return logServerLabel();
            }

            @Override
            public void clearLogs() {
                if (mLogger != null) {
                    mLogger.clear();
                }
                showDismissable("事件日志已清空", 1500);
            }

            @Override
            public void exitApp() {
                moveTaskToBack(true);
            }
        });
    }

    private void applyNativeTransparency(final boolean transparent) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                int color = transparent ? Color.TRANSPARENT : Color.BLACK;
                if (mRoot != null) {
                    mRoot.setBackgroundColor(color);
                }
                if (mGeckoView != null) {
                    mGeckoView.setBackgroundColor(color);
                }
                if (mHole != null) {
                    mHole.setVisibility(transparent ? View.VISIBLE : View.GONE);
                }
                getWindow().setBackgroundDrawable(
                        new ColorDrawable(transparent ? Color.TRANSPARENT : Color.BLACK));
                getWindow().setFormat(transparent
                        ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE);
            }
        });
    }

    private String gameModeLabel() {
        if (mKeyboardRouter != null && mKeyboardRouter.isGameMode()) {
            return "游戏模式：开（方向键转视角，L/确认攻击）";
        }
        return "游戏模式：关";
    }

    private String runOnMainSync(java.util.concurrent.Callable<String> task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                return task.call();
            } catch (Exception e) {
                return "task failed: " + e.getClass().getName() + ": " + e.getMessage();
            }
        }
        final String[] holder = new String[1];
        final Exception[] error = new Exception[1];
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    holder[0] = task.call();
                } catch (Exception e) {
                    error[0] = e;
                }
                synchronized (mReportLock) {
                    mReportLock.notifyAll();
                }
            }
        });
        synchronized (mReportLock) {
            long deadline = SystemClock.elapsedRealtime() + 1000;
            while (holder[0] == null && error[0] == null) {
                long wait = deadline - SystemClock.elapsedRealtime();
                if (wait <= 0) {
                    break;
                }
                try {
                    mReportLock.wait(wait);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }
        if (error[0] != null) {
            return "task failed: " + error[0].getClass().getName() + ": " + error[0].getMessage();
        }
        return holder[0] != null ? holder[0] : "report timed out on main thread";
    }

    private MotionEvent normalizeMouseButtons(MotionEvent event) {
        boolean pcMode = mKeyboardRouter != null && mKeyboardRouter.isPcMode();
        MotionEvent normalized = MouseButtonMapper.normalize(event, pcMode);
        if (normalized != event && mLogger != null) {
            mLogger.logEvent("MOUSE map dev=" + event.getDeviceId()
                    + " raw=0x" + Integer.toHexString(event.getButtonState())
                    + " mapped=0x" + Integer.toHexString(normalized.getButtonState())
                    + " action=" + event.getAction());
        }
        return normalized;
    }

    private void logEvent(String text) {
        if (mLogger != null) {
            mLogger.logEvent(text);
        }
    }

    private void logProcess(String point) {
        logEvent("PROC point=" + point + ' ' + DeviceInfo.processSnapshot(this));
    }

    private String focusSnapshot() {
        return "windowFocus=" + (hasWindowFocus() ? 1 : 0)
                + " geckoFocus=" + (mGeckoView != null && mGeckoView.hasFocus() ? 1 : 0)
                + " rootFocus=" + (mRoot != null && mRoot.hasFocus() ? 1 : 0)
                + " sessionOpen=" + (mSession != null && mSession.isOpen() ? 1 : 0);
    }

    private static String safeUri(String uri) {
        return safeText(uri);
    }

    private static String safeText(String text) {
        if (text == null) {
            return "?";
        }
        return text.replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String errorCategoryName(int category) {
        switch (category) {
            case 1:
                return "UNKNOWN";
            case 2:
                return "SECURITY";
            case 3:
                return "NETWORK";
            case 4:
                return "CONTENT";
            case 5:
                return "URI";
            case 6:
                return "PROXY";
            case 7:
                return "SAFEBROWSING";
            default:
                return "A" + category;
        }
    }

    private String buildReport() {
        return DeviceInfo.build(this,
                mSession != null && mSession.isOpen(),
                mKeyboardRouter != null ? mKeyboardRouter.keyboardCount() : 0);
    }

    private String readEvents() {
        if (mLogger == null) {
            return "";
        }
        return mLogger.readAll();
    }

    private String logServerLabel() {
        if (mLogServer == null) {
            return "日志服务：关闭";
        }
        if (mLogServer.isRunning()) {
            String address = mLogServer.address();
            return "日志服务：" + (address.length() > 0 ? address : "运行中");
        }
        String error = mLogServer.lastError();
        if (error != null && error.length() > 0) {
            return "日志服务：端口不可用 (" + error + ")";
        }
        return "日志服务：关闭";
    }

    private void showStatus(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                mOverlay.setText(text);
                mOverlay.setVisibility(View.VISIBLE);
                mOverlay.bringToFront();
            }
        });
    }

    private void hideStatus() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                mOverlayDismissable = false;
                mHandler.removeCallbacks(mOverlayTimeout);
                mOverlay.setVisibility(View.GONE);
            }
        });
    }

    private void showError(final String uri, final WebRequestError error) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                StringBuilder builder = new StringBuilder();
                builder.append("无法打开云·原神\n");
                builder.append(uri).append('\n');
                builder.append("错误代码：").append(error.code);
                mOverlayDismissable = true;
                mHandler.removeCallbacks(mOverlayTimeout);
                mHandler.postDelayed(mOverlayTimeout, 30000);
                mOverlay.setText(builder.toString());
                mOverlay.setVisibility(View.VISIBLE);
            }
        });
    }

    private void showDismissable(final String text, int timeoutMs) {
        showStatus(text);
        mOverlayDismissable = true;
        mHandler.removeCallbacks(mOverlayTimeout);
        mHandler.postDelayed(mOverlayTimeout, timeoutMs);
    }

    private void restartApp() {
        Intent intent = new Intent(getApplicationContext(), MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pending = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_UPDATE_CURRENT);
        AlarmManager manager = (AlarmManager) getSystemService(ALARM_SERVICE);
        manager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 400, pending);
        Runtime.getRuntime().exit(0);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean result;
        String route;
        if (mToolsMenu != null && mToolsMenu.isShowing()) {
            result = super.dispatchKeyEvent(event);
            route = "menu";
        } else if (mOverlayDismissable && mOverlay != null
                && mOverlay.getVisibility() == View.VISIBLE
                && event.getAction() == KeyEvent.ACTION_DOWN) {
            mOverlayDismissable = false;
            mHandler.removeCallbacks(mOverlayTimeout);
            hideStatus();
            result = true;
            route = "overlay";
        } else if (mKeyboardRouter != null && mKeyboardRouter.route(event)) {
            result = true;
            route = "consumed";
        } else {
            result = super.dispatchKeyEvent(event);
            route = "passed";
        }
        if (mLogger != null) {
            mLogger.logKey(event, mInputState, route);
        }
        return result;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        MotionEvent mapped = normalizeMouseButtons(event);
        if (mLogger != null) {
            mLogger.logMotion(event, mInputState, "activity-generic");
        }
        return super.dispatchGenericMotionEvent(mapped);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        MotionEvent mapped = normalizeMouseButtons(event);
        if (mLogger != null) {
            mLogger.logMotion(event, mInputState, "activity-touch");
        }
        return super.dispatchTouchEvent(mapped);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        logEvent("FOCUS changed " + focusSnapshot());
        if (hasFocus && mSession != null) {
            mSession.setActive(true);
        }
    }
}
