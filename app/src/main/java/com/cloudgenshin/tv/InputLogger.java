package com.cloudgenshin.tv;

import android.content.Context;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

public final class InputLogger {
    public interface State {
        boolean pcMode();

        boolean gameMode();

        boolean menuOpen();

        boolean sessionOpen();
    }

    private static final long MAX_BYTES = 2L * 1024L * 1024L;
    private static final String DIR_NAME = "input_log";
    private static final String LIVE_NAME = "live.log";
    private static final String OLD_NAME = "live.log.1";
    private static final long HOVER_MOVE_INTERVAL_MS = 250L;
    private static final String START_LINE_PREFIX = "=== INPUT LOGGER START";

    private static volatile InputLogger sInstance;

    private final File mDir;
    private final File mLive;
    private final File mOld;
    private final LinkedBlockingQueue<String> mQueue = new LinkedBlockingQueue<>();
    private final Map<Integer, String> mDeviceCache = new HashMap<>();
    private final AtomicInteger mEventCount = new AtomicInteger();
    private final long mStartUptime;
    private Thread mThread;
    private volatile boolean mRunning;
    private BufferedWriter mWriter;
    private long mWritten;
    private long mLastHoverMove;

    private InputLogger(Context context) {
        File base = context.getFilesDir();
        mDir = new File(base, DIR_NAME);
        mLive = new File(mDir, LIVE_NAME);
        mOld = new File(mDir, OLD_NAME);
        mStartUptime = SystemClock.elapsedRealtime();
    }

    public static synchronized InputLogger attach(Context context) {
        if (sInstance == null) {
            sInstance = new InputLogger(context.getApplicationContext());
        }
        sInstance.start();
        return sInstance;
    }

    public static InputLogger get() {
        return sInstance;
    }

    private void start() {
        if (mRunning) {
            return;
        }
        if (!mDir.exists()) {
            mDir.mkdirs();
        }
        mRunning = true;
        mThread = new Thread(new Runnable() {
            @Override
            public void run() {
                pump();
            }
        }, "input-logger");
        mThread.start();
        enqueue(START_LINE_PREFIX + " uptime=" + mStartUptime);
    }

    private void pump() {
        try {
            mWriter = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(mLive, true), "UTF-8"));
            while (mRunning) {
                String line = mQueue.take();
                if (line == null) {
                    continue;
                }
                writeLine(line);
                String extra = mQueue.poll();
                while (extra != null) {
                    writeLine(extra);
                    extra = mQueue.poll();
                }
                mWriter.flush();
            }
        } catch (InterruptedException ignored) {
        } catch (Exception ignored) {
        } finally {
            closeWriter();
        }
    }

    private void writeLine(String line) throws Exception {
        byte[] data = (line + '\n').getBytes("UTF-8");
        if (mWritten >= MAX_BYTES) {
            rotate();
            mWritten = 0L;
        }
        mWriter.write(line);
        mWriter.newLine();
        mWritten += data.length;
    }

    private void rotate() {
        try {
            closeWriter();
            if (mOld.exists()) {
                mOld.delete();
            }
            if (mLive.exists()) {
                mLive.renameTo(mOld);
            }
            mWriter = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(mLive, true), "UTF-8"));
        } catch (Exception ignored) {
        }
    }

    private void closeWriter() {
        if (mWriter != null) {
            try {
                mWriter.flush();
                mWriter.close();
            } catch (Exception ignored) {
            }
            mWriter = null;
        }
    }

    private void enqueue(String line) {
        if (mRunning) {
            mQueue.offer(line);
            mEventCount.incrementAndGet();
        }
    }

    public void logKey(KeyEvent event, State state, String route) {
        StringBuilder sb = new StringBuilder();
        stamp(sb);
        sb.append(" KEY");
        sb.append(" act=").append(actionName(event.getAction()));
        sb.append(" code=").append(KeyEvent.keyCodeToString(event.getKeyCode()));
        sb.append('(').append(event.getKeyCode()).append(')');
        sb.append(" dev=").append(event.getDeviceId());
        appendDevice(sb, event.getDeviceId());
        sb.append(" repeat=").append(event.getRepeatCount());
        sb.append(" scan=").append(event.getScanCode());
        sb.append(" meta=").append(event.getMetaState());
        appendState(sb, state);
        sb.append(" route=").append(route);
        enqueue(sb.toString());
    }

    public void logMotion(MotionEvent event, State state) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            return;
        }
        if (action == MotionEvent.ACTION_HOVER_MOVE) {
            long now = SystemClock.elapsedRealtime();
            if (now - mLastHoverMove < HOVER_MOVE_INTERVAL_MS) {
                return;
            }
            mLastHoverMove = now;
        }
        StringBuilder sb = new StringBuilder();
        stamp(sb);
        sb.append(" MOTION");
        sb.append(" act=").append(motionActionName(action));
        sb.append(" btnState=").append(buttonNames(event.getButtonState()));
        sb.append(" ptr=").append(event.getPointerCount());
        sb.append(" x=").append(trimCoord(event.getX()));
        sb.append(" y=").append(trimCoord(event.getY()));
        if (action == MotionEvent.ACTION_SCROLL) {
            sb.append(" vscroll=").append(trimCoord(event.getAxisValue(MotionEvent.AXIS_VSCROLL)));
            sb.append(" hscroll=").append(trimCoord(event.getAxisValue(MotionEvent.AXIS_HSCROLL)));
        }
        sb.append(" dev=").append(event.getDeviceId());
        appendDevice(sb, event.getDeviceId());
        appendState(sb, state);
        enqueue(sb.toString());
    }

    private void appendDevice(StringBuilder sb, int deviceId) {
        if (deviceId < 0) {
            sb.append(" src=unknown");
            return;
        }
        String cached = mDeviceCache.get(deviceId);
        if (cached == null) {
            InputDevice device = null;
            try {
                device = InputDevice.getDevice(deviceId);
            } catch (Exception ignored) {
            }
            if (device == null) {
                cached = "src=unknown";
            } else {
                cached = "src=" + sourceNames(device.getSources())
                        + " name=\"" + escape(device.getName()) + '\"';
                mDeviceCache.put(deviceId, cached);
                StringBuilder devLine = new StringBuilder();
                stamp(devLine);
                devLine.append(" DEV id=").append(deviceId)
                        .append(" src=").append(sourceNames(device.getSources()))
                        .append(" name=\"").append(escape(device.getName())).append('\"');
                enqueue(devLine.toString());
            }
        }
        sb.append(' ').append(cached);
    }

    private void appendState(StringBuilder sb, State state) {
        if (state == null) {
            sb.append(" pc=? game=? menu=? session=?");
            return;
        }
        sb.append(" pc=").append(state.pcMode() ? 1 : 0);
        sb.append(" game=").append(state.gameMode() ? 1 : 0);
        sb.append(" menu=").append(state.menuOpen() ? 1 : 0);
        sb.append(" session=").append(state.sessionOpen() ? 1 : 0);
    }

    private void stamp(StringBuilder sb) {
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        sb.append('[').append(fmt.format(new Date(System.currentTimeMillis()))).append(']');
    }

    private static String actionName(int action) {
        switch (action) {
            case KeyEvent.ACTION_DOWN:
                return "DOWN";
            case KeyEvent.ACTION_UP:
                return "UP";
            case KeyEvent.ACTION_MULTIPLE:
                return "MULTIPLE";
            default:
                return "A" + action;
        }
    }

    private static String motionActionName(int action) {
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                return "DOWN";
            case MotionEvent.ACTION_UP:
                return "UP";
            case MotionEvent.ACTION_MOVE:
                return "MOVE";
            case MotionEvent.ACTION_CANCEL:
                return "CANCEL";
            case MotionEvent.ACTION_OUTSIDE:
                return "OUTSIDE";
            case MotionEvent.ACTION_POINTER_DOWN:
                return "POINTER_DOWN";
            case MotionEvent.ACTION_POINTER_UP:
                return "POINTER_UP";
            case MotionEvent.ACTION_HOVER_MOVE:
                return "HOVER_MOVE";
            case MotionEvent.ACTION_SCROLL:
                return "SCROLL";
            case MotionEvent.ACTION_HOVER_ENTER:
                return "HOVER_ENTER";
            case MotionEvent.ACTION_HOVER_EXIT:
                return "HOVER_EXIT";
            case MotionEvent.ACTION_BUTTON_PRESS:
                return "BUTTON_PRESS";
            case MotionEvent.ACTION_BUTTON_RELEASE:
                return "BUTTON_RELEASE";
            default:
                return "A" + action;
        }
    }

    private static String sourceNames(int sources) {
        StringBuilder sb = new StringBuilder();
        appendSource(sb, sources, InputDevice.SOURCE_KEYBOARD, "KEYBOARD");
        appendSource(sb, sources, InputDevice.SOURCE_MOUSE, "MOUSE");
        appendSource(sb, sources, InputDevice.SOURCE_DPAD, "DPAD");
        appendSource(sb, sources, InputDevice.SOURCE_TOUCHSCREEN, "TOUCHSCREEN");
        appendSource(sb, sources, InputDevice.SOURCE_GAMEPAD, "GAMEPAD");
        appendSource(sb, sources, InputDevice.SOURCE_STYLUS, "STYLUS");
        appendSource(sb, sources, InputDevice.SOURCE_TOUCHPAD, "TOUCHPAD");
        appendSource(sb, sources, InputDevice.SOURCE_CLASS_JOYSTICK, "JOYSTICK_CLASS");
        if (sb.length() == 0) {
            sb.append("0x").append(Integer.toHexString(sources));
        }
        return sb.toString();
    }

    private static void appendSource(StringBuilder sb, int sources, int source, String label) {
        if ((sources & source) != 0) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(label);
        }
    }

    private static String buttonNames(int buttonState) {
        if (buttonState == 0) {
            return "0";
        }
        StringBuilder sb = new StringBuilder();
        appendButton(sb, buttonState, MotionEvent.BUTTON_PRIMARY, "PRIMARY");
        appendButton(sb, buttonState, MotionEvent.BUTTON_SECONDARY, "SECONDARY");
        appendButton(sb, buttonState, MotionEvent.BUTTON_TERTIARY, "TERTIARY");
        appendButton(sb, buttonState, MotionEvent.BUTTON_BACK, "BACK");
        appendButton(sb, buttonState, MotionEvent.BUTTON_FORWARD, "FORWARD");
        if (sb.length() == 0) {
            sb.append("0x").append(Integer.toHexString(buttonState));
        }
        return sb.toString();
    }

    private static void appendButton(StringBuilder sb, int buttonState, int button,
            String label) {
        if ((buttonState & button) != 0) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(label);
        }
    }

    private static String trimCoord(float value) {
        return String.format(Locale.US, "%.1f", value);
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace('"', '\'').replace('\n', ' ').replace('\r', ' ');
    }

    public int eventCount() {
        return mEventCount.get();
    }

    public long liveBytes() {
        return mLive.exists() ? mLive.length() : 0L;
    }

    public String readAll(int maxChars) {
        StringBuilder builder = new StringBuilder();
        builder.append(readFile(mOld, maxChars / 2));
        builder.append(readFile(mLive, maxChars));
        return builder.toString();
    }

    public String readAll() {
        StringBuilder builder = new StringBuilder();
        builder.append(readFile(mOld, 0));
        builder.append(readFile(mLive, 0));
        return builder.toString();
    }

    public String readFile(File file, int maxChars) {
        if (file == null || !file.exists()) {
            return "";
        }
        FileInputStream in = null;
        try {
            int length = (int) file.length();
            byte[] all = new byte[length];
            in = new FileInputStream(file);
            int offset = 0;
            int read;
            while (offset < length && (read = in.read(all, offset, length - offset)) > 0) {
                offset += read;
            }
            String content = new String(all, 0, offset, "UTF-8");
            if (maxChars > 0 && content.length() > maxChars) {
                content = content.substring(content.length() - maxChars);
            }
            return content;
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public void clear() {
        mQueue.clear();
        mEventCount.set(0);
        mWritten = 0L;
        try {
            if (mOld.exists()) {
                mOld.delete();
            }
            new FileOutputStream(mLive, false).close();
        } catch (Exception ignored) {
        }
    }
}
