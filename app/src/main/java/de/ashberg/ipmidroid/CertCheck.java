package de.ashberg.ipmidroid;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

// Zertifikatsprüfung für einen Host: gültig ist das vom Benutzer bestätigte Zertifikat (SHA-256-Fingerabdruck),
// sonst alles, was die normale Prüfung samt Hostname besteht. Der Rest endet als Untrusted, bevor Daten fließen;
// die Oberfläche zeigt dann den Fingerabdruck zum Bestätigen (Ui.trust). Ohne Android-Abhängigkeit.
public final class CertCheck implements X509TrustManager, HostnameVerifier {

    /** Zertifikat weder bestätigt noch gültig; changed = es war schon ein anderes bestätigt */
    public static final class Untrusted extends CertificateException {
        public final X509Certificate cert;
        public final boolean changed;

        public Untrusted(X509Certificate cert, boolean changed, Throwable cause) {
            super("untrusted certificate " + fingerprint(cert), cause);
            this.cert = cert;
            this.changed = changed;
        }

        /** aus der Ursachenkette holen, sonst null */
        public static Untrusted in(Throwable e) {
            for (; e != null; e = e.getCause()) if (e instanceof Untrusted) return (Untrusted) e;
            return null;
        }
    }

    private final String pin;            // Fingerabdruck oder ""
    private final X509TrustManager system;
    private final SSLSocketFactory factory;
    private volatile Untrusted wrongName;

    public CertCheck(String pin) {
        this.pin = pin;
        try {
            TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            f.init((KeyStore) null);
            X509TrustManager x = null;
            for (TrustManager t : f.getTrustManagers()) if (t instanceof X509TrustManager) x = (X509TrustManager) t;
            if (x == null) throw new IllegalStateException("no X509TrustManager");
            system = x;
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{this}, null);
            factory = ctx.getSocketFactory();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public SSLSocketFactory factory() { return factory; }

    public static String fingerprint(Certificate c) {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(c.getEncoded()))
                b.append(b.length() > 0 ? ":" : "").append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
            return b.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean pinned(Certificate c) { return !pin.isEmpty() && pin.equals(fingerprint(c)); }

    @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        if (chain == null || chain.length == 0) throw new CertificateException("no certificate");
        if (pinned(chain[0])) return;
        try {
            system.checkServerTrusted(chain, authType);
        } catch (CertificateException e) {
            throw new Untrusted(chain[0], !pin.isEmpty(), e);
        }
    }

    @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        throw new CertificateException("client certificates are not supported");
    }

    @Override public X509Certificate[] getAcceptedIssuers() { return system.getAcceptedIssuers(); }

    // Name im Zertifikat; das bestätigte gilt unabhängig vom Namen (BMCs werden oft per IP angesprochen)
    @Override public boolean verify(String host, SSLSession s) {
        try {
            Certificate c = s.getPeerCertificates()[0];
            if (pinned(c) || HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s)) return true;
            wrongName = new Untrusted((X509Certificate) c, !pin.isEmpty(), null);
        } catch (javax.net.ssl.SSLPeerUnverifiedException e) {
            // kein Zertifikat: ablehnen
        }
        return false;
    }

    /** Fehler nach verify() == false, mit dem Zertifikat zum Nachfragen */
    public IOException nameError(IOException e) { return wrongName != null ? new IOException(wrongName) : e; }
}
