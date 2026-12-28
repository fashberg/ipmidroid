package de.ashberg.ipmidroid;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.List;

import de.ashberg.ipmidroid.kvm.AmiKvm;
import de.ashberg.ipmidroid.kvm.Keys;
import de.ashberg.ipmidroid.kvm.KvmView;
import de.ashberg.ipmidroid.kvm.Msg;

// Native Fernkonsole für AMI-MegaRAC-BMCs: eigenes KVM-Protokoll (AmiKvm), eigener Videodecoder, Tastatur und Maus
// als USB-HID-Reports. Andere BMC-Typen laufen über den HTML5-Viewer (WebKvmActivity).
public class KvmActivity extends Activity {

    /** Konsole für einen Host öffnen: Passwort ggf. abfragen, Typ ggf. erkennen, dann nativ oder per Web-Viewer. */
    public static void start(Activity a, Host h) {
        Ui.withPassword(a, h, () -> {
            if (!h.effectiveType().isEmpty()) { launch(a, h); return; }
            Ui.toast(a, a.getString(R.string.detecting));
            Ui.bg(a, () -> { Bmc.open(h).logout(); return null; }, (r, err) -> {
                if (Ui.trust(a, h, err, () -> start(a, h), null)) return;
                if (err != null) { Ui.toast(a, Ui.msg(a, err)); return; }
                HostStore.save(a);
                launch(a, h);
            });
        });
    }

    private static void launch(Activity a, Host h) {
        String t = h.effectiveType();
        if (Host.AMI.equals(t)) a.startActivity(new Intent(a, KvmActivity.class).putExtra("id", h.id));
        else if (Host.ATEN.equals(t)) a.startActivity(new Intent(a, WebKvmActivity.class).putExtra("id", h.id));
        else Ui.toast(a, a.getString(R.string.no_console, HostActivity.typeLabel(a, t)));
    }

    private Host host;
    private AmiKvm kvm;
    private KvmView screen;
    private TextView overlay;
    private KeyBar bar;
    private boolean closing;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        host = HostStore.get(this, getIntent().getStringExtra("id"));
        if (host == null) { finish(); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        bar = new KeyBar(this, host, new HidSink());
        bar.addButton("✕", v -> close());
        bar.addButton(getString(R.string.power), v -> Ui.powerMenu(this, host));
        TextView mouseMode = bar.addButton(getString(R.string.mouse_touchpad), null);
        mouseMode.setOnClickListener(v -> {
            screen.touchpad = !screen.touchpad;
            mouseMode.setText(screen.touchpad ? R.string.mouse_touchpad : R.string.mouse_direct);
            screen.invalidate();
        });
        bar.addButton(getString(R.string.fit), v -> screen.resetZoom());

        FrameLayout stage = new FrameLayout(this);
        screen = new KvmView(this);
        screen.setMouse(this::mouse);
        stage.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        overlay = new TextView(this);
        overlay.setTextColor(Color.WHITE);
        overlay.setTextSize(16);
        overlay.setGravity(Gravity.CENTER);
        overlay.setBackgroundColor(0xAA000000);
        overlay.setText(getString(R.string.connecting_to, host.label()));
        stage.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        stage.addView(bar.input, new FrameLayout.LayoutParams(1, 1));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(bar.view);

        Ui.insets(root);
        setContentView(root);
        hideStatusBar();
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::close);
        connect();
    }

    private void connect() {
        overlay.setVisibility(View.VISIBLE);
        overlay.setText(getString(R.string.connecting_to, host.label()));
        kvm = new AmiKvm(host.baseUrl(), host.user, host.password, host.certPin, new AmiKvm.Listener() {
            @Override public void onStatus(Msg m) {
                runOnUiThread(() -> {
                    overlay.setVisibility(m == null ? View.GONE : View.VISIBLE);
                    if (m != null) overlay.setText(Ui.msg(KvmActivity.this, m, null));
                });
            }

            @Override public void onResize(int w, int h) { screen.resize(w, h); }

            @Override public void onFrame(int x0, int y0, int x1, int y1) {
                screen.update(kvm.dec.fb, kvm.dec.width, x0, y0, x1, y1);
                if (overlay.getVisibility() == View.VISIBLE && kvm.powerOn) runOnUiThread(() -> overlay.setVisibility(View.GONE));
            }

            @Override public void onAccessRequest(String who) {
                runOnUiThread(() -> new AlertDialog.Builder(KvmActivity.this)
                        .setTitle(R.string.access_title)
                        .setMessage(getString(R.string.access_message, who))
                        .setPositiveButton(R.string.access_full, (d, w) -> kvm.answerRequest(AmiKvm.ALLOW_FULL))
                        .setNeutralButton(R.string.access_view, (d, w) -> kvm.answerRequest(AmiKvm.ALLOW_VIEW))
                        .setNegativeButton(R.string.access_deny, (d, w) -> kvm.answerRequest(AmiKvm.DENY))
                        .show());
            }

            @Override public void onAccess(boolean full, Msg info) {
                runOnUiThread(() -> Ui.toast(KvmActivity.this, Ui.msg(KvmActivity.this, info, null)));
            }

            @Override public void onClosed(Exception e) {
                runOnUiThread(() -> {
                    if (closing || isFinishing()) return;
                    if (e == null) { finish(); return; }
                    String error = Ui.msg(KvmActivity.this, e);
                    overlay.setVisibility(View.VISIBLE);
                    overlay.setText(error);
                    if (Ui.trust(KvmActivity.this, host, e, KvmActivity.this::connect, KvmActivity.this::close)) return;
                    new AlertDialog.Builder(KvmActivity.this)
                            .setTitle(R.string.console)
                            .setMessage(error)
                            .setPositiveButton(R.string.close, (d, w) -> close())
                            .setNegativeButton(R.string.retry, (d, w) -> connect())
                            .setCancelable(false)
                            .show();
                });
            }
        });
        // Debug-Build mit Extra "dryrun": Eingaben nur ins Log (adb logcat -s IPMIdroid), nichts an den Server
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && getIntent().getBooleanExtra("dryrun", false)) {
            kvm.dryRun = p -> {
                StringBuilder sb = new StringBuilder(p[25] == 0x30 ? "kbd" : "mouse");
                for (int i = 40; i < p.length; i++) sb.append(String.format(" %02x", p[i]));
                android.util.Log.i("IPMIdroid", sb.toString());
            };
            Ui.toast(this, getString(R.string.dry_run));
        }
        kvm.start();
    }

    // ------------------------------------------------------------ Maus
    private int lastButtons;

    private long viewOnlyHint;

    // Eingaben einer Zuschauer-Sitzung ignoriert das BMC: Hinweis (höchstens alle 15 s)
    private boolean viewOnly() {
        AmiKvm k = kvm;
        if (k == null || !k.viewOnly) return false;
        if (System.currentTimeMillis() - viewOnlyHint > 15000) {
            viewOnlyHint = System.currentTimeMillis();
            Ui.toast(this, getString(R.string.view_only));
        }
        return true;
    }

    private void mouse(int buttons, int x, int y, int wheel) {
        AmiKvm k = kvm;
        if (k == null) return;
        if (buttons != 0) viewOnly();
        // Einrast-Modifier gelten auch für Klicks (Strg+Klick …)
        if (lastButtons == 0 && buttons != 0) {
            int m = modBits(bar.activeMods());
            if (m != 0) k.keyboard(m);
        }
        k.mouse(buttons, x, y, wheel);
        if (lastButtons != 0 && buttons == 0 && !bar.activeMods().isEmpty()) {
            k.keyboard(heldMods);
            bar.releaseOnce();
        }
        lastButtons = buttons;
    }

    // ------------------------------------------------------------ Tastatur als USB-HID
    private int heldMods;                               // Hardware-Tastatur: gedrückte Modifier
    private final List<Integer> heldKeys = new ArrayList<>();

    private static int modBits(List<String> mods) {
        int m = 0;
        for (String s : mods) { Integer b = Keys.MOD.get(s); if (b != null) m |= b; }
        return m;
    }

    private class HidSink implements KeyBar.Sink {
        @Override public void key(String name, List<String> mods) {
            AmiKvm k = kvm;
            if (k == null) return;
            viewOnly();
            int m = modBits(mods);
            Integer mod = Keys.MOD.get(name);
            if (mod != null) {
                k.keyboard(m | mod);
                k.keyboard(m);
            } else {
                Integer code = Keys.HID.get(name);
                if (code == null) return;
                if (m != 0) k.keyboard(m);
                k.keyboard(m, code);
                k.keyboard(m);
            }
            if (m != 0) k.keyboard(heldMods);
        }

        @Override public String text(String text, List<String> mods) {
            StringBuilder bad = new StringBuilder();
            for (char c : text.toCharArray()) {
                String[] e = Keys.forChar(c, host.hostLayout);
                if (e == null) { bad.append(c); continue; }
                List<String> m = new ArrayList<>(mods);
                if ("s".equals(e[1]) && !m.contains("ShiftL")) m.add("ShiftL");
                if ("g".equals(e[1]) && !m.contains("AltGr")) m.add("AltGr");
                key(e[0], m);
                if (e.length > 2) key("Space", new ArrayList<>());     // Akzent-Taste: mit Leertaste das Zeichen selbst
            }
            return bad.toString();
        }

        @Override public void hold(String name, boolean down) {
            AmiKvm k = kvm;
            if (k == null) return;
            Integer mod = Keys.MOD.get(name);
            if (mod != null) {
                heldMods = down ? heldMods | mod : heldMods & ~mod;
            } else {
                Integer code = Keys.HID.get(name);
                if (code == null) return;
                heldKeys.remove(code);
                if (down) heldKeys.add(code);
            }
            int[] keys = new int[Math.min(6, heldKeys.size())];
            for (int i = 0; i < keys.length; i++) keys[i] = heldKeys.get(i);
            k.keyboard(heldMods, keys);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        return bar.dispatch(e) || super.dispatchKeyEvent(e);
    }

    // ------------------------------------------------------------ Lebenszyklus
    private void hideStatusBar() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.statusBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) hideStatusBar();
    }

    private void close() {
        if (closing) return;
        closing = true;
        if (kvm != null) kvm.stop();
        finish();
    }

    // nur noch für Android 11/12, ab 13 über den OnBackInvokedDispatcher (onCreate)
    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { close(); }

    @Override protected void onDestroy() {
        closing = true;
        if (kvm != null) kvm.stop();
        super.onDestroy();
    }
}
