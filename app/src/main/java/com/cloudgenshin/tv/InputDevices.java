package com.cloudgenshin.tv;

import android.view.InputDevice;

public final class InputDevices {
    public static final String SYNTHETIC = "synthetic";
    public static final String MOUSE = "mouse";
    public static final String KEYBOARD = "keyboard";
    public static final String CONTROLLER = "controller";
    public static final String HYBRID = "hybrid";
    public static final String UNKNOWN = "unknown";

    private InputDevices() {
    }

    public static boolean isPcPhysical(int deviceId, int eventSource) {
        return isPhysicalMouse(deviceId, eventSource) || isPhysicalKeyboard(deviceId, eventSource);
    }

    public static boolean isPhysicalMouse(int deviceId, int eventSource) {
        if (deviceId < 0 || deviceId == VirtualMouse.MOUSE_DEVICE_ID) {
            return false;
        }
        InputDevice device = safeDevice(deviceId);
        if (device == null) {
            return false;
        }
        int sources = sources(device, eventSource);
        if (!has(sources, InputDevice.SOURCE_MOUSE)) {
            return false;
        }
        if (has(sources, InputDevice.SOURCE_TOUCHSCREEN)
                || has(sources, InputDevice.SOURCE_STYLUS)
                || has(sources, InputDevice.SOURCE_DPAD)
                || has(sources, InputDevice.SOURCE_GAMEPAD)) {
            return false;
        }
        if (device != null && device.isVirtual()) {
            return false;
        }
        if (device != null && (device.getVendorId() == 0 || device.getProductId() == 0)) {
            return false;
        }
        return true;
    }

    public static boolean isPhysicalKeyboard(int deviceId, int eventSource) {
        if (deviceId < 0 || deviceId == VirtualMouse.MOUSE_DEVICE_ID) {
            return false;
        }
        InputDevice device = safeDevice(deviceId);
        int sources = sources(device, eventSource);
        if (!has(sources, InputDevice.SOURCE_KEYBOARD)) {
            return false;
        }
        if (has(sources, InputDevice.SOURCE_MOUSE)
                || has(sources, InputDevice.SOURCE_TOUCHSCREEN)
                || has(sources, InputDevice.SOURCE_STYLUS)) {
            return false;
        }
        if (device == null || device.isVirtual()) {
            return false;
        }
        String name = device.getName();
        if (isBlockedName(name)) {
            return false;
        }
        return device.getVendorId() > 1 && device.getProductId() > 1;
    }

    public static int pcPhysicalCount() {
        int count = 0;
        int[] deviceIds = InputDevice.getDeviceIds();
        for (int deviceId : deviceIds) {
            if (isPcPhysical(deviceId, 0)) {
                count++;
            }
        }
        return count;
    }

    public static String classify(int deviceId, int eventSource) {
        if (deviceId == VirtualMouse.MOUSE_DEVICE_ID) {
            return SYNTHETIC;
        }
        if (isPhysicalMouse(deviceId, eventSource)) {
            return MOUSE;
        }
        if (isPhysicalKeyboard(deviceId, eventSource)) {
            return KEYBOARD;
        }
        InputDevice device = safeDevice(deviceId);
        int sources = sources(device, eventSource);
        if (has(sources, InputDevice.SOURCE_MOUSE)
                || has(sources, InputDevice.SOURCE_TOUCHSCREEN)
                || has(sources, InputDevice.SOURCE_STYLUS)) {
            return HYBRID;
        }
        if (has(sources, InputDevice.SOURCE_DPAD)
                || has(sources, InputDevice.SOURCE_GAMEPAD)
                || has(sources, InputDevice.SOURCE_KEYBOARD)) {
            return CONTROLLER;
        }
        return UNKNOWN;
    }

    private static InputDevice safeDevice(int deviceId) {
        try {
            return InputDevice.getDevice(deviceId);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int sources(InputDevice device, int eventSource) {
        if (device != null) {
            return device.getSources();
        }
        return eventSource;
    }

    private static boolean has(int sources, int source) {
        return (sources & source) == source;
    }

    private static boolean isBlockedName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase();
        return lower.contains("virtual")
                || lower.contains("sim")
                || lower.contains("cec")
                || lower.contains("keypad")
                || lower.contains("adc")
                || lower.contains("remote")
                || lower.contains("gamepad")
                || lower.contains("controller");
    }
}
