package de.ashberg.ipmidroid;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

// Minimaler HTTP-Client für BMCs. Zertifikate werden geprüft, außer beim Host ist "ungültige ignorieren" gesetzt;
// Cookies werden pro Instanz mitgeführt.
public class Http {
    public static class Resp {
        public int code;
        public String body = "";
        public Map<String, List<String>> headers;
    }

    private static SSLSocketFactory trustAll;
    public final Map<String, String> cookies = new LinkedHashMap<>();
    public final Map<String, String> headers = new LinkedHashMap<>();
    public String basicAuth;     // "user:pass" für Redfish
    public int timeoutMs = 8000;
    public final boolean ignoreCert;

    public Http(boolean ignoreCert) { this.ignoreCert = ignoreCert; }

    /** Socket-Factory passend zur Einstellung; den Hostnamen muss der Aufrufer selbst prüfen (lassen). */
    public SSLSocketFactory sslFactory() throws IOException {
        if (!ignoreCert) return (SSLSocketFactory) SSLSocketFactory.getDefault();
        try { return trustAll(); } catch (Exception e) { throw new IOException(e); }
    }

    // nur für Hosts, bei denen der Benutzer die Prüfung ausdrücklich abgeschaltet hat
    private static synchronized SSLSocketFactory trustAll() throws Exception {
        if (trustAll == null) {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) { }
                public void checkServerTrusted(X509Certificate[] c, String a) { }
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, null);
            trustAll = ctx.getSocketFactory();
        }
        return trustAll;
    }

    public static String form(String... kv) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (b.length() > 0) b.append('&');
            b.append(enc(kv[i])).append('=').append(enc(kv[i + 1]));
        }
        return b.toString();
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    public String cookieHeader() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (b.length() > 0) b.append("; ");
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    public Resp get(String url) throws IOException { return req("GET", url, null, null); }

    public Resp post(String url, String body, String type) throws IOException { return req("POST", url, body, type); }

    public Resp req(String method, String url, String body, String type) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (ignoreCert && c instanceof HttpsURLConnection) {
            ((HttpsURLConnection) c).setSSLSocketFactory(sslFactory());
            ((HttpsURLConnection) c).setHostnameVerifier((h, s) -> true);
        }
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs * 2);
        c.setRequestMethod(method);
        c.setRequestProperty("Accept", "*/*");
        if (!cookies.isEmpty()) c.setRequestProperty("Cookie", cookieHeader());
        if (basicAuth != null) c.setRequestProperty("Authorization", "Basic "
                + java.util.Base64.getEncoder().encodeToString(basicAuth.getBytes(StandardCharsets.UTF_8)));
        for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", type != null ? type : "application/x-www-form-urlencoded");
            try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        r.headers = c.getHeaderFields();
        List<String> sc = r.headers.get("Set-Cookie");
        if (sc == null) sc = r.headers.get("set-cookie");
        if (sc != null) for (String s : sc) {
            String nv = s.split(";", 2)[0];
            int eq = nv.indexOf('=');
            if (eq > 0) cookies.put(nv.substring(0, eq).trim(), nv.substring(eq + 1).trim());
        }
        InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            r.body = bo.toString("UTF-8");
        }
        c.disconnect();
        return r;
    }
}
