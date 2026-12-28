package de.ashberg.ipmidroid.kvm;

import java.util.HashMap;
import java.util.Map;

// Tastennamen (wie in KeyMap/KeyBar) -> USB-HID-Usage-Codes und Modifier-Bits; Zeichen -> Taste je Belegung
// des Servers (Text wird über Tastenpositionen getippt, der Server legt seine Belegung darüber).
public final class Keys {
    private Keys() { }

    public static final Map<String, Integer> HID = new HashMap<>();
    public static final Map<String, Integer> MOD = new HashMap<>();

    /** Zeichen -> {Tastenname, Modifier ("" / "s" Shift / "g" AltGr), tot (Akzent, danach Leertaste)} */
    private static final Map<String, Map<Character, String[]>> LAYOUTS = new HashMap<>();

    static {
        MOD.put("CtrlL", 0x01); MOD.put("ShiftL", 0x02); MOD.put("AltL", 0x04); MOD.put("WinL", 0x08);
        MOD.put("CtrlR", 0x10); MOD.put("ShiftR", 0x20); MOD.put("AltGr", 0x40); MOD.put("WinR", 0x80);
        Object[][] k = {
                {"Escape", 0x29}, {"Tab", 0x2b}, {"Enter", 0x28}, {"Backspace", 0x2a}, {"Delete", 0x4c}, {"Insert", 0x49},
                {"Home", 0x4a}, {"End", 0x4d}, {"PageUp", 0x4b}, {"PageDown", 0x4e}, {"Left", 0x50}, {"Up", 0x52},
                {"Right", 0x4f}, {"Down", 0x51}, {"Space", 0x2c}, {"PrintScreen", 0x46}, {"Pause", 0x48}, {"Menu", 0x65},
                {"CapsLock", 0x39}, {"NumLock", 0x53}, {"ScrollLock", 0x47}, {"Minus", 0x2d}, {"Equal", 0x2e},
                {"BracketLeft", 0x2f}, {"BracketRight", 0x30}, {"Backslash", 0x31}, {"Semicolon", 0x33}, {"Quote", 0x34},
                {"Backquote", 0x35}, {"Comma", 0x36}, {"Period", 0x37}, {"Slash", 0x38}, {"IntlBackslash", 0x64}};
        for (Object[] e : k) HID.put((String) e[0], (Integer) e[1]);
        for (int i = 1; i <= 12; i++) HID.put("F" + i, 0x39 + i);
        for (int i = 0; i < 26; i++) HID.put("Key" + (char) ('A' + i), 0x04 + i);
        for (int i = 1; i <= 9; i++) HID.put("Digit" + i, 0x1d + i);
        HID.put("Digit0", 0x27);

        String[] digits = {"Digit1", "Digit2", "Digit3", "Digit4", "Digit5", "Digit6", "Digit7", "Digit8", "Digit9", "Digit0"};
        String[] punct = {"Minus", "Equal", "BracketLeft", "BracketRight", "Backslash", "Semicolon", "Quote", "Backquote", "Comma", "Period", "Slash"};

        Map<Character, String[]> us = letters(false);
        add(us, digits, "!@#$%^&*()", "s", false);
        add(us, punct, "-=[]\\;'`,./", "", false);
        add(us, punct, "_+{}|:\"~<>?", "s", false);
        LAYOUTS.put("us", us);

        Map<Character, String[]> de = letters(true);
        add(de, digits, "!\"§$%&/()=", "s", false);
        add(de, new String[]{"Digit2", "Digit3", "Digit7", "Digit8", "Digit9", "Digit0", "Minus", "BracketRight", "KeyQ", "KeyE", "KeyM", "IntlBackslash"},
                "²³{[]}\\~@€µ|", "g", false);
        add(de, new String[]{"Minus", "BracketLeft", "BracketRight", "Semicolon", "Quote", "Backslash", "Comma", "Period", "Slash", "IntlBackslash"},
                "ßü+öä#,.-<", "", false);
        add(de, new String[]{"Minus", "BracketLeft", "BracketRight", "Semicolon", "Quote", "Backslash", "Comma", "Period", "Slash", "IntlBackslash", "Backquote"},
                "?Ü*ÖÄ';:_>°", "s", false);
        add(de, new String[]{"Backquote", "Equal"}, "^´", "", true);
        add(de, new String[]{"Equal"}, "`", "s", true);
        LAYOUTS.put("de", de);
    }

    private static Map<Character, String[]> letters(boolean swapYZ) {
        Map<Character, String[]> m = new HashMap<>();
        for (int i = 0; i < 26; i++) {
            char c = (char) ('a' + i);
            String k = "Key" + Character.toUpperCase(c);
            if (swapYZ && c == 'y') k = "KeyZ";
            else if (swapYZ && c == 'z') k = "KeyY";
            m.put(c, new String[]{k, ""});
            m.put(Character.toUpperCase(c), new String[]{k, "s"});
        }
        for (int i = 0; i < 10; i++) m.put((char) ('0' + i), new String[]{"Digit" + i, ""});
        m.put(' ', new String[]{"Space", ""});
        m.put('\n', new String[]{"Enter", ""});
        m.put('\t', new String[]{"Tab", ""});
        return m;
    }

    private static void add(Map<Character, String[]> m, String[] keys, String chars, String mod, boolean dead) {
        for (int i = 0; i < chars.length(); i++)
            m.put(chars.charAt(i), dead ? new String[]{keys[i], mod, "dead"} : new String[]{keys[i], mod});
    }

    /** Zeichen nachschlagen: {Taste, Modifier, ["dead"]} oder null, wenn mit dieser Belegung nicht tippbar. */
    public static String[] forChar(char c, String layout) {
        Map<Character, String[]> m = LAYOUTS.get(layout);
        if (m == null) m = LAYOUTS.get("us");
        if (c == '\r') c = '\n';
        return m.get(c);
    }

    public static boolean isModifier(String name) { return MOD.containsKey(name); }
}
