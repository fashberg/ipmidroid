package de.ashberg.ipmidroid.kvm;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

// Minimaler WebSocket-Client (RFC 6455) für die KVM-Verbindung: nur Binärnachrichten, Ping/Pong, Close.
// Das Zertifikat prüft die übergebene Socket-Factory, den Hostnamen verifyHost.
public final class Ws {
    private final Socket sock;
    private final DataInputStream in;
    private final OutputStream out;
    private final SecureRandom rnd = new SecureRandom();
    private volatile boolean closed;

    private Ws(Socket s) throws IOException {
        sock = s;
        in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 65536));
        out = s.getOutputStream();
    }

    /**
     * @param url      wss://host[:port]/pfad oder ws://…
     * @param cookie   Cookie-Header (oder null)
     * @param protocol Sec-WebSocket-Protocol (oder null)
     */
    public static Ws connect(String url, String cookie, String protocol, SSLSocketFactory ssl, boolean verifyHost,
                             int timeoutMs) throws IOException {
        URI u = URI.create(url);
        boolean tls = "wss".equals(u.getScheme());
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(u.getHost(), port), timeoutMs);
        raw.setTcpNoDelay(true);
        Socket s = tls ? ssl.createSocket(raw, u.getHost(), port, true) : raw;
        if (tls) {
            SSLSocket t = (SSLSocket) s;
            if (verifyHost) {
                SSLParameters p = t.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                t.setSSLParameters(p);
            }
            try { t.startHandshake(); } catch (IOException e) { t.close(); throw e; }
        }
        Ws ws = new Ws(s);
        byte[] key = new byte[16];
        ws.rnd.nextBytes(key);
        String path = (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath())
                + (u.getRawQuery() != null ? "?" + u.getRawQuery() : "");
        String origin = (tls ? "https://" : "http://") + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        StringBuilder req = new StringBuilder()
                .append("GET ").append(path).append(" HTTP/1.1\r\n")
                .append("Host: ").append(u.getHost()).append(u.getPort() > 0 ? ":" + u.getPort() : "").append("\r\n")
                .append("Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\n")
                .append("Sec-WebSocket-Key: ").append(Base64.getEncoder().encodeToString(key)).append("\r\n")
                .append("Origin: ").append(origin).append("\r\n");
        if (protocol != null) req.append("Sec-WebSocket-Protocol: ").append(protocol).append("\r\n");
        if (cookie != null) req.append("Cookie: ").append(cookie).append("\r\n");
        req.append("\r\n");
        ws.out.write(req.toString().getBytes(StandardCharsets.UTF_8));
        ws.out.flush();
        String status = ws.line();
        if (!status.startsWith("HTTP/1.1 101")) {
            s.close();
            throw new KvmException(Msg.WS_REJECTED, status);
        }
        while (!ws.line().isEmpty()) { /* Kopfzeilen überspringen */ }
        s.setSoTimeout(0);
        return ws;
    }

    private String line() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') if (c != '\r') b.write(c);
        if (c < 0 && b.size() == 0) throw new KvmException(Msg.CONNECTION_CLOSED);
        return b.toString("UTF-8");
    }

    /** Nächste Nachricht (Binär oder Text als Bytes); null = Verbindung geschlossen. */
    public byte[] read() throws IOException {
        ByteArrayOutputStream msg = null;
        while (true) {
            int b0 = in.read();
            if (b0 < 0) return null;
            int b1 = in.readUnsignedByte();
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0F;
            long len = b1 & 0x7F;
            if (len == 126) len = in.readUnsignedShort();
            else if (len == 127) len = in.readLong();
            byte[] mask = null;
            if ((b1 & 0x80) != 0) { mask = new byte[4]; in.readFully(mask); }
            if (len > 64L * 1024 * 1024) throw new KvmException(Msg.FRAME_TOO_BIG);
            byte[] p = new byte[(int) len];
            in.readFully(p);
            if (mask != null) for (int i = 0; i < p.length; i++) p[i] ^= mask[i & 3];
            if (op == 8) { close(); return null; }                   // Close
            if (op == 9) { send(0xA, p); continue; }                 // Ping -> Pong
            if (op == 0xA) continue;                                 // Pong
            if (op == 1 || op == 2) { msg = new ByteArrayOutputStream(); }
            if (msg == null) continue;
            msg.write(p);
            if (fin) return msg.toByteArray();
        }
    }

    public void send(byte[] data) throws IOException { send(2, data); }

    private synchronized void send(int op, byte[] data) throws IOException {
        if (closed) throw new KvmException(Msg.CONNECTION_CLOSED);
        int n = data.length;
        byte[] h = new byte[14];
        int hl = 2;
        h[0] = (byte) (0x80 | op);
        if (n < 126) h[1] = (byte) (0x80 | n);
        else if (n < 65536) { h[1] = (byte) (0x80 | 126); h[2] = (byte) (n >> 8); h[3] = (byte) n; hl = 4; }
        else { h[1] = (byte) (0x80 | 127); for (int i = 0; i < 8; i++) h[2 + i] = (byte) ((long) n >>> (56 - 8 * i)); hl = 10; }
        byte[] m = new byte[4];
        rnd.nextBytes(m);
        System.arraycopy(m, 0, h, hl, 4);
        hl += 4;
        byte[] p = new byte[n];
        for (int i = 0; i < n; i++) p[i] = (byte) (data[i] ^ m[i & 3]);
        out.write(h, 0, hl);
        out.write(p);
        out.flush();
    }

    public void close() {
        if (closed) return;
        try { send(8, new byte[0]); } catch (IOException ignored) { }
        closed = true;
        try { sock.close(); } catch (IOException ignored) { }
    }

    public boolean isClosed() { return closed; }
}
