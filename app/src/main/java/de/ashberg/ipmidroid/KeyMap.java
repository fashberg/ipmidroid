package de.ashberg.ipmidroid;

import android.util.SparseArray;
import android.view.KeyEvent;

// Android-Keycode (Tastenposition) -> Tastenname in keys.js
final class KeyMap {
    private KeyMap() { }

    private static final SparseArray<String> MAP = new SparseArray<>();

    static {
        for (int i = 0; i < 26; i++) MAP.put(KeyEvent.KEYCODE_A + i, "Key" + (char) ('A' + i));
        for (int i = 0; i < 10; i++) MAP.put(KeyEvent.KEYCODE_0 + i, "Digit" + i);
        for (int i = 0; i < 12; i++) MAP.put(KeyEvent.KEYCODE_F1 + i, "F" + (i + 1));
        Object[][] m = {
                {KeyEvent.KEYCODE_ESCAPE, "Escape"}, {KeyEvent.KEYCODE_TAB, "Tab"}, {KeyEvent.KEYCODE_ENTER, "Enter"},
                {KeyEvent.KEYCODE_NUMPAD_ENTER, "Enter"}, {KeyEvent.KEYCODE_DEL, "Backspace"},
                {KeyEvent.KEYCODE_FORWARD_DEL, "Delete"}, {KeyEvent.KEYCODE_INSERT, "Insert"},
                {KeyEvent.KEYCODE_MOVE_HOME, "Home"}, {KeyEvent.KEYCODE_MOVE_END, "End"},
                {KeyEvent.KEYCODE_PAGE_UP, "PageUp"}, {KeyEvent.KEYCODE_PAGE_DOWN, "PageDown"},
                {KeyEvent.KEYCODE_DPAD_LEFT, "Left"}, {KeyEvent.KEYCODE_DPAD_RIGHT, "Right"},
                {KeyEvent.KEYCODE_DPAD_UP, "Up"}, {KeyEvent.KEYCODE_DPAD_DOWN, "Down"},
                {KeyEvent.KEYCODE_SPACE, "Space"}, {KeyEvent.KEYCODE_MINUS, "Minus"}, {KeyEvent.KEYCODE_EQUALS, "Equal"},
                {KeyEvent.KEYCODE_LEFT_BRACKET, "BracketLeft"}, {KeyEvent.KEYCODE_RIGHT_BRACKET, "BracketRight"},
                {KeyEvent.KEYCODE_BACKSLASH, "Backslash"}, {KeyEvent.KEYCODE_SEMICOLON, "Semicolon"},
                {KeyEvent.KEYCODE_APOSTROPHE, "Quote"}, {KeyEvent.KEYCODE_GRAVE, "Backquote"},
                {KeyEvent.KEYCODE_COMMA, "Comma"}, {KeyEvent.KEYCODE_PERIOD, "Period"}, {KeyEvent.KEYCODE_SLASH, "Slash"},
                {KeyEvent.KEYCODE_CTRL_LEFT, "CtrlL"}, {KeyEvent.KEYCODE_CTRL_RIGHT, "CtrlR"},
                {KeyEvent.KEYCODE_ALT_LEFT, "AltL"}, {KeyEvent.KEYCODE_ALT_RIGHT, "AltGr"},
                {KeyEvent.KEYCODE_SHIFT_LEFT, "ShiftL"}, {KeyEvent.KEYCODE_SHIFT_RIGHT, "ShiftR"},
                {KeyEvent.KEYCODE_META_LEFT, "WinL"}, {KeyEvent.KEYCODE_META_RIGHT, "WinR"},
                {KeyEvent.KEYCODE_SYSRQ, "PrintScreen"}, {KeyEvent.KEYCODE_BREAK, "Pause"}, {KeyEvent.KEYCODE_MENU, "Menu"},
                {KeyEvent.KEYCODE_CAPS_LOCK, "CapsLock"}, {KeyEvent.KEYCODE_NUM_LOCK, "NumLock"},
                {KeyEvent.KEYCODE_SCROLL_LOCK, "ScrollLock"},
        };
        for (Object[] e : m) MAP.put((Integer) e[0], (String) e[1]);
    }

    static String name(int keyCode) { return MAP.get(keyCode); }
}
