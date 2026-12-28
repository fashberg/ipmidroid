package de.ashberg.ipmidroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Kleinkram für alle Activities
public final class Ui {
    private Ui() { }

    public static final ExecutorService BG = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Job<T> { T run() throws Exception; }
    public interface Done<T> { void done(T result, Exception error); }

    // im Hintergrund ausführen, Ergebnis im UI-Thread (nicht mehr, wenn die Activity schon weg ist)
    public static <T> void bg(Activity a, Job<T> job, Done<T> done) {
        BG.execute(() -> {
            T r = null;
            Exception err = null;
            try { r = job.run(); } catch (Exception e) { err = e; }
            final T fr = r;
            final Exception fe = err;
            MAIN.post(() -> { if (a == null || !a.isDestroyed()) done.done(fr, fe); });
        });
    }

    public static String msg(Exception e) {
        if (e instanceof Bmc.BmcException) return e.getMessage();
        if (e instanceof java.net.SocketTimeoutException) return "Zeitüberschreitung";
        if (e instanceof java.net.UnknownHostException) return "Host nicht gefunden";
        if (e instanceof java.net.ConnectException) return "Keine Verbindung";
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m != null ? ": " + m : "");
    }

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    public static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_LONG).show(); }

    // Edge-to-Edge (targetSdk 35+): Systemleisten und Tastatur als Innenabstand
    // (die ActionBar steckt beim oberen Systemleisten-Abstand schon mit drin)
    public static void insets(View v) {
        final int l = v.getPaddingLeft(), t = v.getPaddingTop(), r = v.getPaddingRight(), b = v.getPaddingBottom();
        v.setOnApplyWindowInsetsListener((view, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime = in.getInsets(WindowInsets.Type.ime());
            view.setPadding(l + s.left, t + s.top, r + s.right, b + Math.max(s.bottom, ime.bottom));
            return in;
        });
    }

    // Passwort fehlt (nicht gespeichert): abfragen, optional doch speichern; dann weiter
    public static void withPassword(Activity a, Host h, Runnable then) {
        if (!h.password.isEmpty()) { then.run(); return; }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 20);
        box.setPadding(p, dp(a, 8), p, 0);
        EditText pw = new EditText(a);
        pw.setHint("Passwort für " + h.user);
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(pw);
        CheckBox save = new CheckBox(a);
        save.setText("Passwort speichern");
        box.addView(save);
        new AlertDialog.Builder(a)
                .setTitle(h.label())
                .setView(box)
                .setPositiveButton("OK", (d, w) -> {
                    h.password = pw.getText().toString();
                    h.savePassword = save.isChecked();
                    HostStore.save(a);
                    then.run();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    public static String actionName(Bmc.Action act) {
        switch (act) {
            case ON: return "Einschalten";
            case SOFT_OFF: return "Herunterfahren (ACPI)";
            case HARD_OFF: return "Hart ausschalten";
            case RESET: return "Reset";
            default: return "Power Cycle";
        }
    }

    // Power-Aktion mit Rückfrage (außer Einschalten) ausführen; after(result) bekommt den neuen Status oder null
    public static void power(Activity a, Host h, Bmc.Action act, Done<Bmc.Power> after) {
        Runnable go = () -> withPassword(a, h, () -> {
            toast(a, actionName(act) + " …");
            bg(a, () -> {
                Bmc b = Bmc.open(h);
                try {
                    b.power(act);
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                    return b.status();
                } finally {
                    b.logout();
                }
            }, (st, err) -> {
                if (err != null) toast(a, actionName(act) + ": " + msg(err));
                else toast(a, actionName(act) + ": gesendet");
                HostStore.save(a);
                if (st != null) StatusCache.put(h.id, st, null);
                if (after != null) after.done(st, err);
            });
        });
        if (act == Bmc.Action.ON) { go.run(); return; }
        new AlertDialog.Builder(a)
                .setTitle(actionName(act) + "?")
                .setMessage(h.label() + " (" + h.address + ")")
                .setPositiveButton(actionName(act), (d, w) -> go.run())
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // Power-Auswahl als Liste (für die Konsole)
    public static void powerMenu(Activity a, Host h) {
        Bmc.Action[] acts = Bmc.Action.values();
        String[] names = new String[acts.length];
        for (int i = 0; i < acts.length; i++) names[i] = actionName(acts[i]);
        new AlertDialog.Builder(a)
                .setTitle("Power – " + h.label())
                .setItems(names, (d, w) -> power(a, h, acts[w], null))
                .show();
    }
}
