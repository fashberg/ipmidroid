package de.ashberg.ipmidroid.kvm;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import de.ashberg.ipmidroid.Http;

// Native KVM-Sitzung zu einem AMI-MegaRAC-BMC (Protokoll wie der HTML5-Viewer):
// Web-Login -> /api/kvm/token -> WebSocket wss://bmc/kvm (Unterprotokoll "binary") mit IVTP-Paketen:
// 8 Byte Kopf (Typ u16, Länge u32, Status u16, little-endian) + Nutzdaten.
// Video: Typ 0x19, fragmentiert (u16 Fragmentnummer, Bit 15 = letztes), im ersten Fragment ein 86-Byte-Bildkopf,
// Bitstrom im ASPEED-AST2100-Format (Ast2100Decoder). Tastatur/Maus: Typ 0x01 mit IUSB-Paket (USB-HID-Report).
public final class AmiKvm {
    public interface Listener {
        void onStatus(String text);              // Fortschritt / Hinweise
        void onResize(int w, int h);
        void onFrame(int x0, int y0, int x1, int y1);
        void onClosed(String error);             // null = normal beendet
        /** eine andere Sitzung möchte die Konsole; mit answerRequest() antworten */
        void onAccessRequest(String who);
        /** eigener Zugriff: true = volle Kontrolle, false = nur Ansicht */
        void onAccess(boolean full, String info);
    }

    // Freigabe zwischen mehreren Sitzungen (KVM-Sharing): Statuscode im unteren Byte, Antwort im oberen
    static final int SHARE_REQ_MASTER = 1, SHARE_WAIT_SLAVE = 2, SHARE_RESPONSE_TO_SLAVE = 4;
    public static final int ALLOW_FULL = 0, DENY = 1, ALLOW_VIEW = 2;
    private byte[] pendingRequest;

    // IVTP-Befehle
    static final int CMD_SEND_HID = 0x01, CMD_RESUME = 0x06, CMD_STOP = 0x08, CMD_GET_FULL_SCREEN = 0x0B,
            CMD_VALIDATE = 0x12, CMD_VALIDATED = 0x13, CMD_KBD_LED = 0x14, CMD_GET_WEB_TOKEN = 0x15,
            CMD_CONNECTION_ALLOWED = 0x17, CMD_VIDEO = 0x19, CMD_KVM_SHARING = 0x20, CMD_POWER_STATUS = 0x22,
            CMD_ACTIVE_CLIENTS = 0x27, CMD_GET_USER_MACRO = 0x28, CMD_SET_NEXT_MASTER = 0x32,
            CMD_DISPLAY_LOCK_SET = 0x33, CMD_MEDIA_LICENSE = 0x35, CMD_KEEP_ALIVE = 0x39,
            CMD_CONNECTION_COMPLETE = 0x3A, CMD_FPS_DIFF = 0x3C, CMD_CONNECTION_FAILED = 0x3B;

    public final Ast2100Decoder dec = new Ast2100Decoder();
    private final String base, user, pass;
    private final Listener l;
    private final Http http = new Http();
    private Ws ws;
    private String csrf = "";
    private volatile boolean stopping;
    private ScheduledExecutorService timer;            // Keepalive und Senden (eine Reihenfolge, nie im UI-Thread)
    private int seq;                                    // IUSB-Sequenznummer
    private final Object decodeLock = new Object();
    public volatile int kbdLeds;                        // Bit 0 Num, 1 Caps, 2 Scroll
    public volatile boolean powerOn = true;
    public volatile boolean viewOnly;
    /** Test: Tastatur-/Mauspakete hierhin statt an den Server (nur Debug-Builds setzen das) */
    public volatile java.util.function.Consumer<byte[]> dryRun;

    public AmiKvm(String baseUrl, String user, String pass, Listener l) {
        timer = Executors.newSingleThreadScheduledExecutor();
        this.base = baseUrl;
        this.user = user;
        this.pass = pass;
        this.l = l;
    }

    public void start() {
        Thread t = new Thread(this::run, "ami-kvm");
        t.setDaemon(true);
        t.start();
    }

    /** Framebuffer des Decoders lesen (synchronisiert mit dem Dekodieren). */
    public Object lock() { return decodeLock; }

    // ------------------------------------------------------------ Ablauf
    private void run() {
        String err = null;
        try {
            l.onStatus("Anmelden …");
            Http.Resp r = http.post(base + "/api/session",
                    Http.form("username", user, "password", pass, "certlogin", "0"), null);
            if (r.code == 401 || r.code == 403) throw new IOException("Anmeldung fehlgeschlagen (Benutzer/Passwort?)");
            JSONObject s = new JSONObject(r.body);
            if (s.optInt("ok", -1) != 0 || !s.has("CSRFToken")) throw new IOException("Anmeldung fehlgeschlagen");
            csrf = s.getString("CSRFToken");
            http.headers.put("X-CSRFTOKEN", csrf);
            boolean reconnectFeature = http.get(base + "/api/configuration/project").body.contains("KVM_SESSION_RECONNECT");
            JSONObject tok = new JSONObject(http.get(base + "/api/kvm/token").body);
            String token = tok.getString("token"), session = tok.optString("session"), clientIp = tok.optString("client_ip");

            l.onStatus("Verbinde Konsole …");
            URI u = URI.create(base);
            String wsUrl = ("https".equals(u.getScheme()) ? "wss://" : "ws://") + u.getHost()
                    + (u.getPort() > 0 ? ":" + u.getPort() : "") + "/kvm";
            ws = Ws.connect(wsUrl, http.cookieHeader(), "binary", Http.trustAll(), 10000);
            timer.scheduleWithFixedDelay(() -> sendNow(hdr(CMD_KEEP_ALIVE, 0, 0, null)), 3, 3, TimeUnit.SECONDS);
            timer.scheduleWithFixedDelay(() -> sendNow(hdr(CMD_FPS_DIFF, 0, 0, null)), 500, 500, TimeUnit.MILLISECONDS);

            Stream st = new Stream();
            byte[] msg;
            while (!stopping && (msg = ws.read()) != null) {
                st.append(msg);
                int[] p;
                while ((p = st.next()) != null) handle(p[0], p[1], st.buf, p[2], p[3], token, session, clientIp, reconnectFeature);
            }
        } catch (Exception e) {
            if (!stopping) err = e.getMessage() != null ? e.getMessage() : e.toString();
        }
        cleanup();
        l.onClosed(err);
    }

    private void handle(int type, int status, byte[] b, int off, int len, String token, String session,
                        String clientIp, boolean reconnect) throws IOException {
        switch (type) {
            case CMD_CONNECTION_ALLOWED: {
                // Sitzung bestätigen (wie sendValidateVideoSessionPkt des Viewers)
                byte[] v = new byte[438];
                put(v, 1, token, 129);
                put(v, 130, clientIp, 65);
                put(v, 195, "domain/username", 129);
                put(v, 324, "00-00-00-00-00-00", 49);
                put(v, 373, URI.create(base).getHost(), 65);
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                if (reconnect) o.write(hdr(CMD_CONNECTION_COMPLETE, 0, 1, null));
                o.write(hdr(CMD_VALIDATE, v.length, 1, v));
                o.write(hdr(CMD_RESUME, 0, 0, null));
                ws.send(o.toByteArray());
                break;
            }
            case CMD_VALIDATED: {
                int res = len > 0 ? b[off] & 0xFF : 0;
                if (res != 1) {
                    String m = res == 2 ? "Benutzer darf keine KVM-Sitzung öffnen"
                            : res == 3 ? "Sitzungsdaten ungültig (Reconnect)" : res == 8 ? "Sitzung nicht registriert" : "Sitzung ungültig";
                    throw new IOException("BMC lehnt die Konsole ab: " + m);
                }
                l.onStatus(null);
                break;
            }
            case CMD_CONNECTION_FAILED:
                throw new IOException("BMC: Verbindung abgelehnt (maximale Sitzungszahl erreicht?)");
            case CMD_MEDIA_LICENSE: {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                o.write(hdr(CMD_DISPLAY_LOCK_SET, 1, 0, new byte[]{2}));
                o.write(hdr(CMD_GET_USER_MACRO, 0, 0, null));
                byte[] c = new byte[0x23];
                put(c, 0, session, 0x23);
                o.write(hdr(CMD_GET_WEB_TOKEN, c.length, 0, c));
                o.write(hdr(CMD_POWER_STATUS, 0, 0, null));
                ws.send(o.toByteArray());
                break;
            }
            case CMD_ACTIVE_CLIENTS:
                ws.send(hdr(CMD_GET_FULL_SCREEN, 0, 1, null));
                break;
            case CMD_KBD_LED:
                if (len > 0) kbdLeds = b[off] & 0xFF;
                break;
            case CMD_POWER_STATUS:
                powerOn = status == 1;
                if (!powerOn) l.onStatus("Server ist ausgeschaltet");
                break;
            case CMD_STOP:
                throw new IOException(status == 2 ? "KVM-Dienst des BMC wurde neu gestartet"
                        : status == 4 ? "Sitzung von einem anderen Benutzer beendet" : "BMC hat die Sitzung beendet (" + status + ")");
            case CMD_KVM_SHARING:
            case CMD_SET_NEXT_MASTER: {
                int lo = status & 0xFF, hi = status >> 8;
                byte[] info = new byte[len];
                System.arraycopy(b, off, info, 0, len);
                if (lo == SHARE_REQ_MASTER) {
                    pendingRequest = info;
                    l.onAccessRequest(strings(info));
                } else if (lo == SHARE_WAIT_SLAVE) {
                    l.onStatus("Eine andere Sitzung hat die Konsole – warte auf Freigabe …");
                } else if (lo == SHARE_RESPONSE_TO_SLAVE) {
                    if (hi == 0 || hi == 3) { viewOnly = false; l.onAccess(true, hi == 3 ? "keine Antwort der anderen Sitzung – volle Kontrolle" : "volle Kontrolle erteilt"); }
                    else if (hi == 2 || hi == 6) { viewOnly = true; l.onAccess(false, "nur Ansicht (von der anderen Sitzung so freigegeben)"); }
                    else if (hi == 7) { viewOnly = true; l.onAccess(false, "nur Ansicht: die bisherige Sitzung verbindet sich gerade neu"); }
                    else if (hi == 1 || hi == 8) { ws.send(hdr(CMD_STOP, 0, 0, null)); throw new IOException("Die andere Sitzung hat den Zugriff abgelehnt"); }
                }
                break;
            }
            case CMD_VIDEO:
                video(b, off, len);
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------ Video
    private final ByteArrayOutputStream frame = new ByteArrayOutputStream();
    private int fW, fH, fSize, fTab, fAdv;
    private boolean f420, inFrame;

    private void video(byte[] b, int off, int len) {
        if (len < 2) return;
        int frag = (b[off] & 0xFF) | (b[off + 1] & 0xFF) << 8;
        int p = off + 2, n = len - 2;
        if ((frag & 0x7FFF) == 0) {
            if (n < 86) return;
            // 86-Byte-Kopf: Auflösung, Tabellenwahl, 4:2:0, komprimierte Größe
            fW = u16(b, p + 4);
            fH = u16(b, p + 6);
            fTab = b[p + 44] & 0xFF;
            fAdv = b[p + 47] & 0xFF;
            f420 = b[p + 55] != 0;
            fSize = u32(b, p + 69);
            frame.reset();
            inFrame = true;
            p += 86;
            n -= 86;
        }
        if (!inFrame) return;
        frame.write(b, p, n);
        if ((frag & 0x8000) != 0 || frame.size() >= fSize) {
            inFrame = false;
            byte[] data = frame.toByteArray();
            boolean resized = false;
            synchronized (decodeLock) {
                if (fW > 0 && fH > 0 && (fW != dec.width || fH != dec.height)) { dec.setSize(fW, fH); resized = true; }
                if (dec.width > 0) dec.decode(data, Math.min(data.length, fSize), fTab, fAdv, f420);
            }
            if (resized) l.onResize(fW, fH);
            if (dec.dirtyX1 > dec.dirtyX0) l.onFrame(dec.dirtyX0, dec.dirtyY0, dec.dirtyX1, dec.dirtyY1);
        }
    }

    // ------------------------------------------------------------ Tastatur / Maus (USB-HID über IUSB)
    private byte[] iusb(int devType, int proto, int devNum, int ifNum, byte[] data) {
        byte[] p = new byte[8 + 32 + data.length];
        p[0] = CMD_SEND_HID;
        int size = 32 + data.length;
        p[2] = (byte) size;
        p[3] = (byte) (size >> 8);
        byte[] sig = "IUSB    ".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(sig, 0, p, 8, 8);
        p[16] = 1;                 // Version 1.0
        p[17] = 0;
        p[18] = 0x20;              // Kopflänge
        p[20] = (byte) data.length;
        p[25] = (byte) devType;
        p[26] = (byte) proto;
        p[27] = (byte) 0x80;       // vom Client
        p[28] = (byte) devNum;
        p[29] = (byte) ifNum;
        int s;
        synchronized (this) { s = seq++; }
        p[32] = (byte) s;
        p[33] = (byte) (s >> 8);
        p[34] = (byte) (s >> 16);
        p[35] = (byte) (s >> 24);
        int sum = 0;
        for (int i = 8; i < 40; i++) sum += p[i] & 0xFF;
        p[19] = (byte) (-sum);     // Prüfsumme: Kopf summiert sich zu 0
        System.arraycopy(data, 0, p, 40, data.length);
        return p;
    }

    private void sendInput(byte[] p) {
        java.util.function.Consumer<byte[]> d = dryRun;
        if (d != null) d.accept(p); else sendSafe(p);
    }

    /** Tastatur-Report: Modifier-Bits (USB) und bis zu 6 gedrückte Tasten (HID-Usage-Codes). */
    public void keyboard(int mods, int... keys) {
        byte[] d = new byte[9];
        d[0] = 8;
        d[1] = (byte) mods;
        int n = 0;
        for (int k : keys) if (k != 0 && n < 6) d[3 + n++] = (byte) k;
        d[2] = (byte) n;
        sendInput(iusb(0x30, 0x10, 2, 0, d));
    }

    /** Maus absolut: x/y in Bildpunkten des Servers, Tasten Bit 0 links, 1 rechts, 2 Mitte, Rad ±. */
    public void mouse(int buttons, int x, int y, int wheel) {
        int w = Math.max(1, dec.width), h = Math.max(1, dec.height);
        int ax = (int) Math.max(0, Math.min(32767, Math.round(x * 32768.0 / w)));
        int ay = (int) Math.max(0, Math.min(32767, Math.round(y * 32768.0 / h)));
        byte[] d = {6, (byte) buttons, (byte) ax, (byte) (ax >> 8), (byte) ay, (byte) (ay >> 8), (byte) wheel};
        sendInput(iusb(0x31, 0x20, 2, 1, d));
    }

    /** Antwort auf onAccessRequest: ALLOW_FULL, ALLOW_VIEW oder DENY */
    public void answerRequest(int decision) {
        byte[] info = pendingRequest;
        pendingRequest = null;
        if (info == null) return;
        if (decision == ALLOW_FULL) viewOnly = true;     // wir geben die Kontrolle ab
        sendSafe(hdr(CMD_KVM_SHARING, info.length, SHARE_REQ_MASTER + (decision << 8), info));
    }

    // lesbare Zeichenfolgen aus Sitzungsdaten (Benutzer, IP)
    private static String strings(byte[] b) {
        StringBuilder sb = new StringBuilder(), cur = new StringBuilder();
        for (byte x : b) {
            if (x >= 0x20 && x < 0x7F) cur.append((char) x);
            else { if (cur.length() >= 2) sb.append(sb.length() > 0 ? ", " : "").append(cur); cur.setLength(0); }
        }
        if (cur.length() >= 2) sb.append(sb.length() > 0 ? ", " : "").append(cur);
        return sb.toString();
    }

    // ------------------------------------------------------------ Hilfen
    static byte[] hdr(int type, int size, int status, byte[] payload) {
        byte[] p = new byte[8 + (payload != null ? payload.length : 0)];
        p[0] = (byte) type;
        p[1] = (byte) (type >> 8);
        p[2] = (byte) size;
        p[3] = (byte) (size >> 8);
        p[4] = (byte) (size >> 16);
        p[5] = (byte) (size >> 24);
        p[6] = (byte) status;
        p[7] = (byte) (status >> 8);
        if (payload != null) System.arraycopy(payload, 0, p, 8, payload.length);
        return p;
    }

    private static void put(byte[] dst, int off, String s, int max) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(b, 0, dst, off, Math.min(b.length, max - 1));
    }

    private static int u16(byte[] b, int p) { return (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8; }

    private static int u32(byte[] b, int p) { return u16(b, p) | u16(b, p + 2) << 16; }

    // aus jedem Thread: über den Sende-Thread verschicken
    private void sendSafe(byte[] p) {
        ScheduledExecutorService t = timer;
        if (t == null) return;
        try { t.execute(() -> sendNow(p)); } catch (java.util.concurrent.RejectedExecutionException ignored) { }
    }

    private void sendNow(byte[] p) {
        Ws w = ws;
        if (w == null || w.isClosed()) return;
        try { w.send(p); } catch (IOException ignored) { }
    }

    /** Sitzung beenden (Netzwerk im Hintergrund, darf aus dem UI-Thread kommen). */
    public void stop() {
        if (stopping) return;
        stopping = true;
        Thread t = new Thread(this::cleanup, "ami-kvm-stop");
        t.start();
    }

    private synchronized void cleanup() {
        if (timer != null) { timer.shutdownNow(); timer = null; }
        Ws w = ws;
        if (w != null && !w.isClosed()) {
            try { w.send(hdr(CMD_STOP, 0, 0, null)); } catch (IOException ignored) { }
            w.close();
        }
        if (!csrf.isEmpty()) {
            try { http.req("DELETE", base + "/api/session", null, null); } catch (IOException ignored) { }
            csrf = "";
        }
    }

    // IVTP-Pakete aus dem Datenstrom schneiden (eine WebSocket-Nachricht kann mehrere oder Teile enthalten)
    private static final class Stream {
        byte[] buf = new byte[1 << 16];
        int start, end;

        void append(byte[] m) {
            if (end + m.length > buf.length) {
                int live = end - start;
                byte[] nb = live + m.length > buf.length ? new byte[Math.max(buf.length * 2, live + m.length)] : buf;
                System.arraycopy(buf, start, nb, 0, live);
                buf = nb;
                start = 0;
                end = live;
            }
            System.arraycopy(m, 0, buf, end, m.length);
            end += m.length;
        }

        /** {Typ, Status, Offset, Länge} des nächsten vollständigen Pakets oder null */
        int[] next() {
            if (end - start < 8) return null;
            int type = u16(buf, start), size = u32(buf, start + 2), status = u16(buf, start + 6);
            if (size < 0 || end - start < 8 + size) return null;
            int[] r = {type, status, start + 8, size};
            start += 8 + size;
            return r;
        }
    }
}
