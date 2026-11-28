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
    private static final int MAX_ARCHIVES = 3;
    private static final String DIR_NAME = "input_log";
    private static final String LIVE_NAME = "live.log";
    private static final long HOVER_MOVE_INTERVAL_MS = 250L;
    private static final long DRAG_MOVE_INTERVAL_MS = 80L;
    private static final String START_LINE_PREFIX = "=== INPUT LOGGER START";

    private static volatile InputLogger sInstance;

    private static final class MotionSample {
        long lastLogUptime;
        int lastLoggedAction = -1;
        int seenButtons;
        int seenAction = -1;
        boolean hasLogged;
        float lastLogX;
        float lastLogY;
    }

    private final File mDir;
    private final File mLive;
    private final LinkedBlockingQueue<String> mQueue = new LinkedBlockingQueue<>();
    private final Map<Integer, String> mDeviceCache = new HashMap<>();
    private final Map<String, MotionSample> mMotionSamples = new HashMap<>();
    private final AtomicInteger mEventCount = new AtomicInteger();
    private final long mStartUptime;
    private Thread mThread;
    private volatile boolean mRunning;
    private BufferedWriter mWriter;
    private long mWritten;
    private long mMotionSeen;
    private long mMotionLogged;

    private InputLogger(Context context) {
        File base = context.getFilesDir();
        mDir = new File(base, DIR_NAME);
        mLive = new File(mDir, LIVE_NAME);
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
            mWritten = mLive.length();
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
            for (int index = MAX_ARCHIVES - 1; index > 1; index--) {
                File older = archiveFile(index);
                if (older.exists()) {
                    older.delete();
                }
            }
            for (int index = MAX_ARCHIVES - 1; index > 1; index--) {
                File previous = archiveFile(index - 1);
                if (previous.exists()) {
                    previous.renameTo(archiveFile(index));
                }
            }
            if (mLive.exists()) {
                mLive.renameTo(archiveFile(1));
            }
            mWriter = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(mLive, true), "UTF-8"));
        } catch (Exception ignored) {
        }
    }

    private File archiveFile(int index) {
        return new File(mDir, LIVE_NAME + "." + index);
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
        sb.append(" eventSrc=0x").append(Integer.toHexString(event.getSource()));
        sb.append(" kind=").append(InputDevices.classify(event.getDeviceId(), event.getSource()));
        sb.append(" pcDev=").append(InputDevices.isPcPhysical(event.getDeviceId(), event.getSource()) ? 1 : 0);
        sb.append(" repeat=").append(event.getRepeatCount());
        sb.append(" scan=").append(event.getScanCode());
        sb.append(" meta=0x").append(Integer.toHexString(event.getMetaState()));
        sb.append(" flags=0x").append(Integer.toHexString(event.getFlags()));
        sb.append(" et=").append(event.getEventTime());
        sb.append(" down=").append(event.getDownTime());
        sb.append(" heldMs=").append(event.getEventTime() - event.getDownTime());
        appendState(sb, state);
        sb.append(" route=").append(route);
        enqueue(sb.toString());
    }

    public void logMotion(MotionEvent event, State state, String stage) {
        int action = event.getActionMasked();
        int buttons = event.getButtonState();
        long now = SystemClock.elapsedRealtime();
        String sampleKey = stage + '#' + event.getDeviceId();
        MotionSample sample = mMotionSamples.get(sampleKey);
        if (sample == null) {
            sample = new MotionSample();
            mMotionSamples.put(sampleKey, sample);
        }
        int previousButtons = sample.seenButtons;
        int previousAction = sample.seenAction;
        sample.seenButtons = buttons;
        sample.seenAction = action;
        if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_OUTSIDE) {
            sample.seenButtons = 0;
        }
        mMotionSeen++;

        boolean movement = action == MotionEvent.ACTION_MOVE
                || action == MotionEvent.ACTION_HOVER_MOVE;
        if (movement) {
            long interval = buttons == 0 ? HOVER_MOVE_INTERVAL_MS : DRAG_MOVE_INTERVAL_MS;
            boolean firstAfterOtherAction = previousAction != MotionEvent.ACTION_MOVE
                    && previousAction != MotionEvent.ACTION_HOVER_MOVE;
            boolean buttonChange = previousButtons != buttons;
            if (!firstAfterOtherAction && !buttonChange
                    && now - sample.lastLogUptime < interval) {
                return;
            }
        }

        sample.lastLogUptime = now;
        sample.lastLoggedAction = action;
        mMotionLogged++;
        StringBuilder sb = new StringBuilder();
        stamp(sb);
        sb.append(" MOTION");
        sb.append(" stage=").append(stage);
        sb.append(" act=").append(motionActionName(action));
        sb.append(" rawAct=0x").append(Integer.toHexString(event.getAction()));
        sb.append(" actionIndex=").append(event.getActionIndex());
        sb.append(" btnState=").append(buttonNames(buttons));
        sb.append(" btnRaw=0x").append(Integer.toHexString(buttons));
        if (previousButtons != buttons) {
            sb.append(" btnDelta=0x").append(Integer.toHexString(previousButtons))
                    .append(">0x").append(Integer.toHexString(buttons));
        }
        sb.append(" ptr=").append(event.getPointerCount());
        sb.append(" hist=").append(event.getHistorySize());
        sb.append(" tool=").append(event.getPointerCount() > 0
                ? toolName(event.getToolType(0)) : "NONE");
        sb.append(" x=").append(trimCoord(event.getX()));
        sb.append(" y=").append(trimCoord(event.getY()));
        if (movement && sample.hasLogged) {
            sb.append(" dx=").append(trimCoord(event.getX() - sample.lastLogX));
            sb.append(" dy=").append(trimCoord(event.getY() - sample.lastLogY));
        }
        sb.append(" rawX=").append(trimCoord(event.getRawX()));
        sb.append(" rawY=").append(trimCoord(event.getRawY()));
        sb.append(" pressure=").append(trimCoord(event.getPressure()));
        sb.append(" size=").append(trimCoord(event.getSize()));
        sample.hasLogged = true;
        sample.lastLogX = event.getX();
        sample.lastLogY = event.getY();
        if (action == MotionEvent.ACTION_SCROLL) {
            sb.append(" vscroll=").append(trimCoord(event.getAxisValue(MotionEvent.AXIS_VSCROLL)));
            sb.append(" hscroll=").append(trimCoord(event.getAxisValue(MotionEvent.AXIS_HSCROLL)));
        }
        sb.append(" dev=").append(event.getDeviceId());
        appendDevice(sb, event.getDeviceId());
        sb.append(" eventSrc=0x").append(Integer.toHexString(event.getSource()));
        sb.append(" kind=").append(InputDevices.classify(event.getDeviceId(), event.getSource()));
        sb.append(" pcDev=").append(InputDevices.isPcPhysical(event.getDeviceId(), event.getSource()) ? 1 : 0);
        sb.append(" meta=0x").append(Integer.toHexString(event.getMetaState()));
        sb.append(" edge=0x").append(Integer.toHexString(event.getEdgeFlags()));
        sb.append(" et=").append(event.getEventTime());
        sb.append(" down=").append(event.getDownTime());
        sb.append(" heldMs=").append(event.getEventTime() - event.getDownTime());
        appendState(sb, state);
        enqueue(sb.toString());
    }

    public void logEvent(String text) {
        StringBuilder sb = new StringBuilder();
        stamp(sb);
        sb.append(" EVENT ").append(text);
        enqueue(sb.toString());
    }

    public void clearDeviceCache() {
        mDeviceCache.clear();
    }

    public void logDeviceEvent(String text, int deviceId) {
        StringBuilder sb = new StringBuilder();
        stamp(sb);
        sb.append(" EVENT ").append(text);
        appendDevice(sb, deviceId);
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
                        + " srcRaw=0x" + Integer.toHexString(device.getSources())
                        + " name=\"" + escape(device.getName()) + '\"';
                mDeviceCache.put(deviceId, cached);
                StringBuilder devLine = new StringBuilder();
                stamp(devLine);
                devLine.append(" DEV id=").append(deviceId)
                        .append(" src=").append(sourceNames(device.getSources()))
                        .append(" srcRaw=0x").append(Integer.toHexString(device.getSources()))
                        .append(" name=\"").append(escape(device.getName())).append('\"')
                        .append(" descriptor=\"").append(escape(device.getDescriptor())).append('\"')
                        .append(" vendor=").append(device.getVendorId())
                        .append(" product=").append(device.getProductId())
                        .append(" controller=").append(device.getControllerNumber())
                        .append(" keyboardType=").append(device.getKeyboardType())
                        .append(" virtual=").append(device.isVirtual() ? 1 : 0)
                        .append(" class=").append(InputDevices.classify(deviceId, device.getSources()));
                InputDevice.MotionRange vertical = device.getMotionRange(
                        MotionEvent.AXIS_VSCROLL, InputDevice.SOURCE_MOUSE);
                devLine.append(" vscrollRange=").append(vertical != null ? 1 : 0);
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
        sb.append(" up=").append(SystemClock.elapsedRealtime());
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
        if ((sources & source) == source) {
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
        appendButton(sb, buttonState, 0x20, "STYLUS_PRIMARY");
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

    private static String toolName(int toolType) {
        switch (toolType) {
            case MotionEvent.TOOL_TYPE_FINGER:
                return "FINGER";
            case MotionEvent.TOOL_TYPE_STYLUS:
                return "STYLUS";
            case MotionEvent.TOOL_TYPE_MOUSE:
                return "MOUSE";
            case MotionEvent.TOOL_TYPE_ERASER:
                return "ERASER";
            default:
                return "UNKNOWN(" + toolType + ')';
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

    public String motionStats() {
        return "seen=" + mMotionSeen + " logged=" + mMotionLogged
                + " sampledOut=" + (mMotionSeen - mMotionLogged);
    }

    public String buttonSnapshot() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, MotionSample> entry : mMotionSamples.entrySet()) {
            MotionSample sample = entry.getValue();
            boolean released = sample.seenAction == MotionEvent.ACTION_UP
                    || sample.seenAction == MotionEvent.ACTION_CANCEL
                    || sample.seenAction == MotionEvent.ACTION_OUTSIDE;
            if (sample.seenButtons != 0 && !released) {
                if (out.length() > 0) {
                    out.append("; ");
                }
                out.append(entry.getKey()).append('=')
                        .append(buttonNames(sample.seenButtons))
                        .append("(0x").append(Integer.toHexString(sample.seenButtons)).append(')')
                        .append(" lastAction=")
                        .append(motionActionName(sample.seenAction));
            }
        }
        return out.length() > 0 ? out.toString() : "none";
    }

    public int eventCount() {
        return mEventCount.get();
    }

    public long liveBytes() {
        return mLive.exists() ? mLive.length() : 0L;
    }

    public String readAll(int maxChars) {
        StringBuilder builder = new StringBuilder();
        for (File file : archiveFiles()) {
            builder.append(readFile(file, maxChars));
        }
        return builder.toString();
    }

    public String readAll() {
        StringBuilder builder = new StringBuilder();
        for (File file : archiveFiles()) {
            builder.append(readFile(file, 0));
        }
        return builder.toString();
    }

    public String archiveSummary() {
        StringBuilder builder = new StringBuilder();
        for (File file : archiveFiles()) {
            if (builder.length() > 0) {
                builder.append("; ");
            }
            builder.append(file.getName()).append('=').append(file.length());
        }
        return builder.length() > 0 ? builder.toString() : "(empty)";
    }

    private File[] archiveFiles() {
        File[] files = new File[MAX_ARCHIVES];
        files[0] = mLive;
        for (int index = 1; index < MAX_ARCHIVES; index++) {
            files[index] = archiveFile(index);
        }
        return files;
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
        mMotionSamples.clear();
        mDeviceCache.clear();
        mMotionSeen = 0L;
        mMotionLogged = 0L;
        try {
            for (File file : archiveFiles()) {
                if (file.exists()) {
                    file.delete();
                }
            }
            new FileOutputStream(mLive, false).close();
        } catch (Exception ignored) {
        }
        logEvent("LOG cleared");
    }
}
