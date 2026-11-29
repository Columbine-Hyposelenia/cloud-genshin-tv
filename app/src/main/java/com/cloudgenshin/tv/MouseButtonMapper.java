package com.cloudgenshin.tv;

import android.view.MotionEvent;
import android.view.MotionEvent.PointerCoords;
import android.view.MotionEvent.PointerProperties;

/**
 * Normalizes the old Amlogic/USB HID button layout to the standard Android/PC
 * mouse layout before events reach GeckoView.
 *
 * <p>The observed physical mouse reports right as {@link MotionEvent#BUTTON_BACK} and middle as
 * {@code 0x20 (STYLUS_PRIMARY)}; Android also synthesizes {@code KEYCODE_BACK} and
 * {@code KEYCODE_MENU} for those buttons. The key side is consumed by KeyboardRouter, while this
 * class rewrites the MotionEvent button bits so the web page receives SECONDARY/TERTIARY instead.</p>
 */
public final class MouseButtonMapper {
    private static final int STYLUS_PRIMARY = 0x20;

    private MouseButtonMapper() {
    }

    public static boolean appliesTo(MotionEvent event, boolean pcMode) {
        return event != null
                && pcMode
                && InputDevices.isPhysicalMouse(event.getDeviceId(), event.getSource());
    }

    public static MotionEvent normalize(MotionEvent event, boolean pcMode) {
        if (event == null || !appliesTo(event, pcMode)) {
            return event;
        }
        int rawButtons = event.getButtonState();
        int mappedButtons = standardize(rawButtons);
        if (mappedButtons == rawButtons) {
            return event;
        }
        return copyWithButtons(event, mappedButtons);
    }

    public static int standardize(int buttons) {
        int mapped = 0;
        if ((buttons & MotionEvent.BUTTON_PRIMARY) != 0) {
            mapped |= MotionEvent.BUTTON_PRIMARY;
        }
        if ((buttons & MotionEvent.BUTTON_SECONDARY) != 0) {
            mapped |= MotionEvent.BUTTON_SECONDARY;
        }
        if ((buttons & MotionEvent.BUTTON_TERTIARY) != 0) {
            mapped |= MotionEvent.BUTTON_TERTIARY;
        }
        if ((buttons & MotionEvent.BUTTON_BACK) != 0) {
            mapped |= MotionEvent.BUTTON_SECONDARY;
        }
        if ((buttons & STYLUS_PRIMARY) != 0) {
            mapped |= MotionEvent.BUTTON_TERTIARY;
        }
        int preserved = buttons
                & ~(MotionEvent.BUTTON_PRIMARY
                | MotionEvent.BUTTON_SECONDARY
                | MotionEvent.BUTTON_TERTIARY
                | MotionEvent.BUTTON_BACK
                | STYLUS_PRIMARY);
        return mapped | preserved;
    }

    private static MotionEvent copyWithButtons(MotionEvent event, int buttons) {
        int pointerCount = event.getPointerCount();
        PointerProperties[] properties = new PointerProperties[pointerCount];
        PointerCoords[] coords = new PointerCoords[pointerCount];
        for (int index = 0; index < pointerCount; index++) {
            properties[index] = new PointerProperties();
            coords[index] = new PointerCoords();
            event.getPointerProperties(index, properties[index]);
            event.getPointerCoords(index, coords[index]);
        }

        MotionEvent normalized = MotionEvent.obtain(
                event.getDownTime(),
                event.getEventTime(),
                event.getAction(),
                pointerCount,
                properties,
                coords,
                event.getMetaState(),
                buttons,
                event.getXPrecision(),
                event.getYPrecision(),
                event.getDeviceId(),
                event.getEdgeFlags(),
                event.getSource(),
                event.getFlags());

        for (int history = 0; history < event.getHistorySize(); history++) {
            PointerCoords[] historyCoords = new PointerCoords[pointerCount];
            for (int index = 0; index < pointerCount; index++) {
                PointerCoords item = new PointerCoords();
                item.x = event.getHistoricalX(index, history);
                item.y = event.getHistoricalY(index, history);
                item.pressure = event.getHistoricalPressure(index, history);
                item.size = event.getHistoricalSize(index, history);
                historyCoords[index] = item;
            }
            normalized.addBatch(event.getHistoricalEventTime(history),
                    historyCoords, event.getMetaState());
        }
        return normalized;
    }
}
