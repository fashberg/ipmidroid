package de.ashberg.ipmidroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Tastenleiste der Fernkonsole: Strg/Alt/AltGr/Shift/Win einrastend – einmal tippen =
// für die nächste Taste, zweimal = fest, dreimal = aus; Sondertasten; ✎ Text am Stück; ⌨ Bildschirmtastatur.
// Wohin die Tasten gehen, entscheidet der Sink (nativ per USB-HID oder über den Web-Viewer).
public final class KeyBar {
    public interface Sink {
        void key(String name, List<String> mods);           // drücken und loslassen
        String text(String text, List<String> mods);         // Zeichen tippen; Rückgabe: nicht tippbare Zeichen
        void hold(String name, boolean down);                // Hardware-Tastatur: einzeln runter/hoch
    }

    // Name, Beschriftung; null = übersetzt, siehe label()
    private static final String[][] MODS = {{"CtrlL", null}, {"AltL", "Alt"}, {"AltGr", "AltGr"}, {"ShiftL", "Shift"}, {"WinL", "Win"}};
    private static final String[][] KEYS = {
            {"CAD", null}, {"Escape", "Esc"}, {"Tab", "Tab"}, {"Enter", "Enter"},
            {"Up", "↑"}, {"Down", "↓"}, {"Left", "←"}, {"Right", "→"},
            {"Delete", null}, {"Backspace", "⌫"}, {"Insert", null}, {"Home", null}, {"End", null},
            {"PageUp", null}, {"PageDown", null},
            {"F1", "F1"}, {"F2", "F2"}, {"F3", "F3"}, {"F4", "F4"}, {"F5", "F5"}, {"F6", "F6"},
            {"F7", "F7"}, {"F8", "F8"}, {"F9", "F9"}, {"F10", "F10"}, {"F11", "F11"}, {"F12", "F12"},
            {"Space", null}, {"PrintScreen", null}, {"Pause", "Pause"}, {"Menu", null}};

    private final Activity a;
    private final Host host;
    private final Sink sink;
    private final Map<String, Integer> mods = new LinkedHashMap<>();   // Name -> 1 (einmal) | 2 (fest)
    private final Map<String, TextView> modButtons = new LinkedHashMap<>();
    private TextView kbdButton;
    private boolean kbdWanted;
    public final KeyInput input;
    public final LinearLayout view;
    private final LinearLayout extra;

    public KeyBar(Activity a, Host host, Sink sink) {
        this.a = a;
        this.host = host;
        this.sink = sink;
        input = new KeyInput(a);

        view = new LinearLayout(a);
        view.setBackgroundColor(a.getColor(R.color.bar));
        view.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Ui.dp(a, 4);
        view.setPadding(pad, pad, pad, pad);

        HorizontalScrollView sv = new HorizontalScrollView(a);
        sv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(a);
        sv.addView(row);
        view.addView(sv, new LinearLayout.LayoutParams(0, -2, 1));

        extra = new LinearLayout(a);
        row.addView(extra);
        row.addView(gap());
        for (String[] m : MODS) {
            mods.put(m[0], 0);
            TextView t = key(label(m), v -> { mods.put(m[0], (mods.get(m[0]) + 1) % 3); showMods(); });
            modButtons.put(m[0], t);
            row.addView(t);
        }
        row.addView(gap());
        for (String[] k : KEYS) row.addView(key(label(k), v -> press(k[0])));

        view.addView(key("✎", v -> textDialog()));
        kbdButton = key("⌨", v -> toggleKeyboard());
        view.addView(kbdButton);
        showMods();
    }

    private String label(String[] k) {
        if (k[1] != null) return k[1];
        switch (k[0]) {
            case "CtrlL": return a.getString(R.string.key_ctrl);
            case "CAD": return a.getString(R.string.key_cad);
            case "Delete": return a.getString(R.string.key_delete);
            case "Insert": return a.getString(R.string.key_insert);
            case "Home": return a.getString(R.string.key_home);
            case "End": return a.getString(R.string.key_end);
            case "PageUp": return a.getString(R.string.key_pageup);
            case "PageDown": return a.getString(R.string.key_pagedown);
            case "Space": return a.getString(R.string.key_space);
            case "PrintScreen": return a.getString(R.string.key_print);
            case "Menu": return a.getString(R.string.key_menu);
            default: return k[0];
        }
    }

    /** Knopf links in der Leiste ergänzen (vor den Modifiern). */
    public TextView addButton(String label, View.OnClickListener l) {
        TextView t = key(label, l);
        extra.addView(t);
        return t;
    }

    private View gap() {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(a, 8), 1));
        return v;
    }

    public TextView key(String label, View.OnClickListener l) {
        TextView t = new TextView(a);
        t.setText(label);
        t.setTextColor(a.getColor(R.color.keyText));
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(Ui.dp(a, 44));
        t.setMinHeight(Ui.dp(a, 42));
        int p = Ui.dp(a, 10);
        t.setPadding(p, 0, p, 0);
        t.setBackgroundResource(R.drawable.key_bg);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);
        t.setLayoutParams(lp);
        return t;
    }

    public static void highlight(Context c, TextView t, boolean on) {
        t.setBackgroundTintList(on ? ColorStateList.valueOf(c.getColor(R.color.keyOn)) : null);
    }

    private void showMods() {
        for (Map.Entry<String, TextView> e : modButtons.entrySet()) {
            int s = mods.get(e.getKey());
            e.getValue().setBackgroundTintList(s == 0 ? null
                    : ColorStateList.valueOf(a.getColor(s == 1 ? R.color.keyOn : R.color.keyLock)));
        }
    }

    /** aktive Einrast-Modifier (für Mausklicks mit Strg/Shift …) */
    public List<String> activeMods() {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, Integer> e : mods.entrySet()) if (e.getValue() > 0) l.add(e.getKey());
        return l;
    }

    /** einmalige Modifier nach einer Taste/einem Klick lösen */
    public void releaseOnce() {
        for (Map.Entry<String, Integer> e : mods.entrySet()) if (e.getValue() == 1) e.setValue(0);
        showMods();
    }

    public void press(String name) {
        if ("CAD".equals(name)) {
            List<String> m = new ArrayList<>();
            m.add("CtrlL");
            m.add("AltL");
            sink.key("Delete", m);
        } else {
            sink.key(name, activeMods());
        }
        releaseOnce();
    }

    public void type(String text) {
        if (text.isEmpty()) return;
        String bad = sink.text(text, activeMods());
        if (bad != null && !bad.isEmpty())
            Ui.toast(a, a.getString(R.string.not_typeable, host.hostLayout.toUpperCase(Locale.ROOT), bad));
        releaseOnce();
    }

    public void backspace(int n) {
        for (int i = 0; i < n; i++) sink.key("Backspace", new ArrayList<>());
    }

    private void textDialog() {
        EditText e = new EditText(a);
        e.setMinLines(3);
        e.setGravity(Gravity.TOP);
        e.setHint(R.string.text_hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        FrameLayout box = new FrameLayout(a);
        int p = Ui.dp(a, 20);
        box.setPadding(p, Ui.dp(a, 8), p, 0);
        box.addView(e);
        new AlertDialog.Builder(a)
                .setTitle(a.getString(R.string.text_title, host.hostLayout.toUpperCase(Locale.ROOT)))
                .setView(box)
                .setPositiveButton(R.string.text_type, (d, w) -> type(e.getText().toString()))
                .setNegativeButton(R.string.cancel, null)
                .show();
        e.requestFocus();
    }

    private void toggleKeyboard() {
        InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        kbdWanted = !kbdWanted;
        if (kbdWanted) {
            input.requestFocus();
            imm.showSoftInput(input, 0);
        } else {
            imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        highlight(a, kbdButton, kbdWanted);
    }

    /** Hardware-Tastatur (USB/Bluetooth, auch adb): aus Activity.dispatchKeyEvent; true = verbraucht */
    public boolean dispatch(KeyEvent e) {
        int kc = e.getKeyCode();
        if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_VOLUME_UP || kc == KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        String name = KeyMap.name(kc);
        if (name == null) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) sink.hold(name, true);
        else if (e.getAction() == KeyEvent.ACTION_DOWN) { sink.hold(name, false); sink.hold(name, true); }   // Autorepeat
        else if (e.getAction() == KeyEvent.ACTION_UP) sink.hold(name, false);
        return true;
    }

    // Bildschirmtastatur: eigenes "Textfeld" ohne Text; neue Zeichen werden getippt, Löschen = Rücktaste
    public final class KeyInput extends View {
        private String composing = "";

        KeyInput(Context c) {
            super(c);
            setFocusable(true);
            setFocusableInTouchMode(true);
        }

        @Override public boolean onCheckIsTextEditor() { return true; }

        @Override public InputConnection onCreateInputConnection(EditorInfo out) {
            out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_ACTION_NONE;
            return new BaseInputConnection(this, false) {
                @Override public boolean commitText(CharSequence t, int pos) {
                    replaceComposing(t.toString());
                    composing = "";
                    return true;
                }

                @Override public boolean setComposingText(CharSequence t, int pos) {
                    replaceComposing(t.toString());
                    composing = t.toString();
                    return true;
                }

                @Override public boolean finishComposingText() {
                    composing = "";
                    return true;
                }

                @Override public boolean deleteSurroundingText(int before, int after) {
                    backspace(before);
                    return true;
                }

                @Override public boolean sendKeyEvent(KeyEvent e) {
                    if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
                    // Zeichen als Text (Belegung beachten), alles andere (Rücktaste, Enter, Pfeile ...) als Taste
                    int ch = e.getUnicodeChar();
                    String name = KeyMap.name(e.getKeyCode());
                    if (ch >= 32) type(String.valueOf((char) ch));
                    else if (name != null) press(name);
                    return true;
                }

                @Override public boolean performEditorAction(int action) {
                    press("Enter");
                    return true;
                }
            };
        }

        // Wortvorschlags-Komposition: Unterschied alt/neu als Rücktasten + neue Zeichen
        private void replaceComposing(String now) {
            int p = 0;
            while (p < now.length() && p < composing.length() && now.charAt(p) == composing.charAt(p)) p++;
            backspace(composing.length() - p);
            type(now.substring(p));
        }
    }
}
