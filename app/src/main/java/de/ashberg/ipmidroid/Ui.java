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

import java.text.DateFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import de.ashberg.ipmidroid.kvm.KvmException;
import de.ashberg.ipmidroid.kvm.Msg;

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

    public static String msg(Context c, Exception e) {
        if (e instanceof Bmc.BmcException) return c.getString(((Bmc.BmcException) e).res, ((Bmc.BmcException) e).args);
        if (e instanceof KvmException) return msg(c, ((KvmException) e).msg, ((KvmException) e).arg);
        if (e instanceof java.net.SocketTimeoutException) return c.getString(R.string.err_timeout);
        if (e instanceof java.net.UnknownHostException) return c.getString(R.string.err_unknown_host);
        if (e instanceof java.net.ConnectException) return c.getString(R.string.err_connect);
        CertCheck.Untrusted u = CertCheck.Untrusted.in(e);
        if (u != null) return c.getString(u.changed ? R.string.err_cert_changed : R.string.err_cert);
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m != null ? ": " + m : "");
    }

    /**
     * Scheiterte es am Zertifikat? Dann Fingerabdruck zeigen und fragen: "Vertrauen" merkt ihn beim Host und ruft retry
     * auf, sonst läuft cancelled (darf null sein). false = anderer Fehler (oder keiner), nichts passiert.
     */
    public static boolean trust(Activity a, Host h, Exception err, Runnable retry, Runnable cancelled) {
        CertCheck.Untrusted u = CertCheck.Untrusted.in(err);
        if (u == null) return false;
        String pin = CertCheck.fingerprint(u.cert);
        new AlertDialog.Builder(a)
                .setTitle(u.changed ? R.string.cert_changed_title : R.string.cert_title)
                .setMessage(a.getString(u.changed ? R.string.cert_changed_message : R.string.cert_message, h.label())
                        + "\n\n" + a.getString(R.string.cert_details, pin, u.cert.getSubjectX500Principal().getName(),
                        u.cert.getIssuerX500Principal().getName(),
                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(u.cert.getNotAfter())))
                .setPositiveButton(R.string.cert_trust, (d, w) -> {
                    h.certPin = pin;
                    HostStore.save(a);
                    retry.run();
                })
                .setNegativeButton(R.string.cancel, (d, w) -> { if (cancelled != null) cancelled.run(); })
                .setCancelable(cancelled == null)
                .show();
        return true;
    }

    // Texte zu den Codes der KVM-Sitzung (kvm/ kommt ohne Android-Ressourcen aus)
    public static String msg(Context c, Msg m, String arg) {
        switch (m) {
            case LOGIN: return c.getString(R.string.kvm_login);
            case LOGIN_FAILED: return c.getString(R.string.err_login);
            case LOGIN_CREDENTIALS: return c.getString(R.string.err_login_credentials);
            case CONNECTING: return c.getString(R.string.kvm_connecting);
            case NO_PERMISSION: return c.getString(R.string.kvm_rejected, c.getString(R.string.kvm_no_permission));
            case RECONNECT_INVALID: return c.getString(R.string.kvm_rejected, c.getString(R.string.kvm_reconnect_invalid));
            case NOT_REGISTERED: return c.getString(R.string.kvm_rejected, c.getString(R.string.kvm_not_registered));
            case SESSION_INVALID: return c.getString(R.string.kvm_rejected, c.getString(R.string.kvm_session_invalid));
            case CONNECTION_FAILED: return c.getString(R.string.kvm_connection_failed);
            case SERVER_OFF: return c.getString(R.string.kvm_server_off);
            case SERVICE_RESTARTED: return c.getString(R.string.kvm_service_restarted);
            case ENDED_BY_USER: return c.getString(R.string.kvm_ended_by_user);
            case ENDED: return c.getString(R.string.kvm_ended, arg);
            case WAITING: return c.getString(R.string.kvm_waiting);
            case FULL_NO_ANSWER: return c.getString(R.string.kvm_full_no_answer);
            case FULL_GRANTED: return c.getString(R.string.kvm_full_granted);
            case VIEW_GRANTED: return c.getString(R.string.kvm_view_granted);
            case VIEW_RECONNECT: return c.getString(R.string.kvm_view_reconnect);
            case DENIED: return c.getString(R.string.kvm_denied);
            case WS_REJECTED: return c.getString(R.string.kvm_ws_rejected, arg);
            case CONNECTION_CLOSED: return c.getString(R.string.kvm_connection_closed);
            case FRAME_TOO_BIG: return c.getString(R.string.kvm_frame_too_big);
            default: return m.name();
        }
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
        pw.setHint(a.getString(R.string.password_for, h.user));
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(pw);
        CheckBox save = new CheckBox(a);
        save.setText(R.string.save_password);
        box.addView(save);
        new AlertDialog.Builder(a)
                .setTitle(h.label())
                .setView(box)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    h.password = pw.getText().toString();
                    h.savePassword = save.isChecked();
                    HostStore.save(a);
                    then.run();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public static String actionName(Context c, Bmc.Action act) {
        switch (act) {
            case ON: return c.getString(R.string.action_on);
            case SOFT_OFF: return c.getString(R.string.action_soft_off);
            case HARD_OFF: return c.getString(R.string.action_hard_off);
            case RESET: return c.getString(R.string.action_reset);
            default: return c.getString(R.string.action_cycle);
        }
    }

    public static String powerName(Context c, Bmc.Power p) {
        return p == Bmc.Power.ON ? c.getString(R.string.status_on) : p == Bmc.Power.OFF ? c.getString(R.string.status_off) : "?";
    }

    // Power-Aktion mit Rückfrage (außer Einschalten) ausführen; after(result) bekommt den neuen Status oder null
    public static void power(Activity a, Host h, Bmc.Action act, Done<Bmc.Power> after) {
        Runnable go = () -> withPassword(a, h, () -> {
            toast(a, actionName(a, act) + " …");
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
                // nach dem Bestätigen von vorn, also auch mit neuer Rückfrage: nichts doppelt auslösen
                if (trust(a, h, err, () -> power(a, h, act, after), null)) return;
                if (err != null) toast(a, actionName(a, act) + ": " + msg(a, err));
                else toast(a, a.getString(R.string.action_sent, actionName(a, act)));
                HostStore.save(a);
                if (st != null) StatusCache.put(h.id, st, null);
                if (after != null) after.done(st, err);
            });
        });
        if (act == Bmc.Action.ON) { go.run(); return; }
        new AlertDialog.Builder(a)
                .setTitle(actionName(a, act) + "?")
                .setMessage(h.label() + " (" + h.address + ")")
                .setPositiveButton(actionName(a, act), (d, w) -> go.run())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // Power-Auswahl als Liste (für die Konsole)
    public static void powerMenu(Activity a, Host h) {
        Bmc.Action[] acts = Bmc.Action.values();
        String[] names = new String[acts.length];
        for (int i = 0; i < acts.length; i++) names[i] = actionName(a, acts[i]);
        new AlertDialog.Builder(a)
                .setTitle(a.getString(R.string.power_title, h.label()))
                .setItems(names, (d, w) -> power(a, h, acts[w], null))
                .show();
    }
}
