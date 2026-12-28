package de.ashberg.ipmidroid;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Locale;

// Fernkonsole über den HTML5-Viewer des BMC in einer WebView (Fallback für BMCs ohne nativen Client,
// z. B. Supermicro X9–X12 mit ATEN-Firmware). Tasten gehen über assets/keys.js (IPMIK) an den Viewer.
public class WebKvmActivity extends Activity {
    private Host host;
    private Bmc bmc;
    private WebView web;
    private TextView overlay;
    private KeyBar bar;
    private String keysJs = "";
    private boolean bootstrapped, closing, certError;
    private final Handler main = new Handler(Looper.getMainLooper());

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        host = HostStore.get(this, getIntent().getStringExtra("id"));
        if (host == null) { finish(); return; }
        try (InputStream in = getAssets().open("keys.js")) {
            // nicht readAllBytes(): das gibt es erst ab Android 13
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            keysJs = bo.toString("UTF-8");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        bar = new KeyBar(this, host, new JsSink());
        bar.addButton("✕", v -> close());
        bar.addButton(getString(R.string.power), v -> Ui.powerMenu(this, host));

        FrameLayout stage = new FrameLayout(this);
        web = new WebView(this);
        // die WebView bekommt keinen Fokus: Tastatur läuft nur über unsere Eingabe (sonst öffnet ein Tippen ins
        // Bild die Android-Tastatur für das Textfeld des Viewers)
        web.setFocusable(false);
        web.setFocusableInTouchMode(false);
        stage.addView(web, new FrameLayout.LayoutParams(-1, -1));
        overlay = new TextView(this);
        overlay.setTextColor(Color.WHITE);
        overlay.setTextSize(16);
        overlay.setGravity(Gravity.CENTER);
        overlay.setBackgroundColor(0xCC000000);
        overlay.setText(getString(R.string.connecting_to, host.label()));
        stage.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        stage.addView(bar.input, new FrameLayout.LayoutParams(1, 1));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(bar.view);

        Ui.insets(root);
        setContentView(root);
        hideStatusBar();

        // Debug-Build: WebView per chrome://inspect bzw. DevTools-Protokoll erreichbar (zum Testen)
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            WebView.setWebContentsDebuggingEnabled(true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "IPMIdroid");
        web.setWebChromeClient(new WebChromeClient() {
            // der AMI-Viewer schließt sich bei Fehlern per window.close()
            @Override public void onCloseWindow(WebView w) { close(); }
        });
        web.setWebViewClient(new Client());

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::close);
        }
        connect();
    }

    // Typ ggf. erst erkennen (kurz per HTTP anmelden), dann den Viewer laden
    private void connect() {
        if (!host.effectiveType().isEmpty()) { load(); return; }
        Ui.bg(this, () -> { Bmc.open(host).logout(); return null; }, (r, err) -> {
            if (Ui.trust(this, host, err, this::connect, this::close)) return;
            if (err != null) { fail(Ui.msg(this, err)); return; }
            HostStore.save(this);
            load();
        });
    }

    private void load() {
        bmc = Bmc.create(host, host.effectiveType());
        if (!bmc.hasKvm()) { fail(getString(R.string.no_html5_console, bmc.typeName())); return; }
        bootstrapped = false;
        certError = false;
        web.loadUrl(bmc.kvmStartUrl());
    }

    private void fail(String m) {
        overlay.setVisibility(View.VISIBLE);
        overlay.setText(m);
        new AlertDialog.Builder(this)
                .setTitle(R.string.console)
                .setMessage(m)
                .setPositiveButton(R.string.close, (d, w) -> close())
                .setNegativeButton(R.string.retry, (d, w) -> { overlay.setText(R.string.connecting); connect(); })
                .setCancelable(false)
                .show();
    }

    private class Client extends WebViewClient {
        // die normale Prüfung ist hier schon gescheitert: nur das bestätigte Zertifikat des Hosts gilt noch
        @Override public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
            X509Certificate c = e.getCertificate().getX509Certificate();
            boolean own = c != null && sameHost(e.getUrl());
            if (own && CertCheck.fingerprint(c).equals(host.certPin)) { h.proceed(); return; }
            h.cancel();
            if (!own || certError || closing) return;
            certError = true;
            CertCheck.Untrusted u = new CertCheck.Untrusted(c, !host.certPin.isEmpty(), null);
            overlay.setText(Ui.msg(WebKvmActivity.this, u));
            Ui.trust(WebKvmActivity.this, host, u, WebKvmActivity.this::connect, WebKvmActivity.this::close);
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return !sameHost(r.getUrl().toString());
        }

        @Override public void onPageFinished(WebView v, String url) {
            if (closing || certError || bmc == null) return;
            if (!bootstrapped && url.startsWith(bmc.kvmStartUrl())) {
                bootstrapped = true;
                String js = bmc.kvmBootstrapJs();
                if (js != null) v.evaluateJavascript(js, null);
                return;
            }
            overlay.setVisibility(View.GONE);
            v.evaluateJavascript(keysJs + ";" + PAGE_TWEAKS, null);
        }
    }

    // Seite zoombar machen (Viewer setzt user-scalable=no) und auf Bildbreite einpassen: die Layout-Breite folgt
    // der Breite des Videobilds, die WebView zoomt dann so weit heraus, dass alles sichtbar ist
    private static final String PAGE_TWEAKS = "(function(){if(window.__ipmiFit)return;window.__ipmiFit=1;var last=0;"
            + "function fit(){var c=document.querySelector('#kvm canvas, canvas'),w=c&&c.width>100?c.width+40:0;"
            + "if(!w||w==last)return;last=w;var m=document.querySelector('meta[name=viewport]');"
            + "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}"
            + "m.setAttribute('content','width='+w+',minimum-scale=0.1,maximum-scale=5,user-scalable=yes');}"
            + "fit();setInterval(fit,1500);})();";

    private boolean sameHost(String url) {
        try {
            return URI.create(url).getHost().equalsIgnoreCase(URI.create(host.baseUrl()).getHost());
        } catch (Exception e) {
            return false;
        }
    }

    private class Bridge {
        @JavascriptInterface public void fail(String m) {
            // "login" kommt aus Bmc.kvmBootstrapJs(), alles andere ist ein Fehlertext des Browsers
            main.post(() -> WebKvmActivity.this.fail("login".equals(m) ? getString(R.string.err_login) : m));
        }
    }

    // ------------------------------------------------------------ Tasten über keys.js
    private long viewOnlyHint;

    private void js(String cmd, android.webkit.ValueCallback<String> cb) {
        if (web == null || closing) return;
        web.evaluateJavascript(keysJs + ";" + cmd, cb);
    }

    // meldet, wenn die Sitzung nur Zuschauer ist (Tasten kommen dann nicht an)
    private void checkViewOnly() {
        js("IPMIK.viewOnly()", r -> {
            if ("true".equals(r) && System.currentTimeMillis() - viewOnlyHint > 15000) {
                viewOnlyHint = System.currentTimeMillis();
                Ui.toast(this, getString(R.string.view_only_web));
            }
        });
    }

    private class JsSink implements KeyBar.Sink {
        @Override public void key(String name, List<String> mods) {
            js("IPMIK.key(" + JSONObject.quote(name) + "," + new JSONArray(mods) + ")", null);
            checkViewOnly();
        }

        @Override public String text(String text, List<String> mods) {
            js("IPMIK.text(" + JSONObject.quote(text) + "," + JSONObject.quote(host.hostLayout) + "," + new JSONArray(mods) + ")", bad -> {
                if (bad != null && bad.length() > 2 && !"null".equals(bad))
                    Ui.toast(WebKvmActivity.this, getString(R.string.not_typeable, host.hostLayout.toUpperCase(Locale.ROOT), bad));
            });
            checkViewOnly();
            return null;
        }

        @Override public void hold(String name, boolean down) {
            js("IPMIK.hold(" + JSONObject.quote(name) + "," + down + ")", null);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        return bar.dispatch(e) || super.dispatchKeyEvent(e);
    }

    private void hideStatusBar() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.statusBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    // ------------------------------------------------------------ Schließen: Sitzung im BMC abmelden
    private void close() {
        if (closing) return;
        String js = bmc != null ? bmc.kvmLogoutJs() : null;
        closing = true;
        if (js != null && web != null) {
            web.evaluateJavascript(js, null);
            main.postDelayed(this::finish, 600);
        } else {
            finish();
        }
    }

    // nur noch für Android 11/12, ab 13 über den OnBackInvokedDispatcher (onCreate)
    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { close(); }

    @Override protected void onDestroy() {
        if (web != null) {
            ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) hideStatusBar();
    }
}
