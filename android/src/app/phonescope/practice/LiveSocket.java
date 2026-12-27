package app.phonescope.practice;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * A small WebSocket client for wss:// addresses: the app has no libraries, and Android has no client of its own.
 *
 * It goes through the phone's proxy as every request of the app does, so Wiresay sees the connection:
 * a tunnel through the proxy (CONNECT), TLS inside it with the certificates the phone trusts, then the handshake.
 * Text messages only, which is all the practice server sends.
 */
final class LiveSocket {
    interface Listener {
        void onOpen();
        void onMessage(String text);
        /** The connection is over. 1006: it went without a goodbye. */
        void onClosed(int code, String reason);
        /** It never opened. status: the HTTP code the server refused with, or 0 when there was no answer. */
        void onFailed(int status, Exception error);
    }

    private static final int CONNECT_MS = 10_000;
    private final URI uri;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private volatile Socket socket;
    private OutputStream out;
    private volatile boolean closed;

    LiveSocket(String url, Listener listener) {
        this.uri = URI.create(url);
        this.listener = listener;
    }

    /** Opens the connection and reads it until it ends: call on a thread of its own. */
    void run() {
        DataInputStream in;
        try {
            in = open();
        } catch (Refused e) {
            if (!closed) listener.onFailed(e.status, e);
            return;
        } catch (Exception e) {
            shut();
            if (!closed) listener.onFailed(0, e);
            return;
        }
        listener.onOpen();
        int code = 1006;
        String reason = "";
        try {
            ByteArrayOutputStream parts = new ByteArrayOutputStream();
            while (true) {
                int first = in.readUnsignedByte();
                int second = in.readUnsignedByte();
                long length = second & 0x7f;
                if (length == 126) length = in.readUnsignedShort();
                else if (length == 127) length = in.readLong();
                if (length < 0 || length > 4 * 1024 * 1024) throw new IOException("Message too large");
                byte[] mask = (second & 0x80) != 0 ? new byte[4] : null;
                if (mask != null) in.readFully(mask);
                byte[] data = new byte[(int) length];
                in.readFully(data);
                if (mask != null) for (int i = 0; i < data.length; i++) data[i] ^= mask[i % 4];
                int opcode = first & 0x0f;
                boolean last = (first & 0x80) != 0;
                if (opcode == 0x8) {  // the other side says goodbye
                    if (data.length >= 2) {
                        code = ((data[0] & 0xff) << 8) | (data[1] & 0xff);
                        reason = new String(data, 2, data.length - 2, StandardCharsets.UTF_8);
                    } else {
                        code = 1005;
                    }
                    try { frame(0x8, data); } catch (IOException ignored) { }
                    break;
                } else if (opcode == 0x9) {
                    frame(0xA, data);  // ping -> pong
                } else if (opcode == 0x0 || opcode == 0x1 || opcode == 0x2) {
                    parts.write(data);
                    if (last) {
                        String text = new String(parts.toByteArray(), StandardCharsets.UTF_8);
                        parts.reset();
                        listener.onMessage(text);
                    }
                }
            }
        } catch (IOException e) {
            // 1006 stays: it went without a goodbye
        }
        shut();
        if (!closed) listener.onClosed(code, reason);
    }

    private DataInputStream open() throws Exception {
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        Socket plain = new Socket();
        socket = plain;
        Proxy proxy = Proxy.NO_PROXY;
        for (Proxy p : ProxySelector.getDefault().select(URI.create("https://" + host + ":" + port + "/"))) {
            if (p.type() == Proxy.Type.HTTP) { proxy = p; break; }
        }
        if (proxy == Proxy.NO_PROXY) {
            plain.connect(new InetSocketAddress(host, port), CONNECT_MS);
        } else {
            InetSocketAddress at = (InetSocketAddress) proxy.address();
            plain.connect(at.isUnresolved() ? new InetSocketAddress(at.getHostName(), at.getPort()) : at, CONNECT_MS);
            plain.setSoTimeout(CONNECT_MS);
            String target = host + ":" + port;
            plain.getOutputStream().write(("CONNECT " + target + " HTTP/1.1\r\nHost: " + target + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            int status = status(head(plain.getInputStream()));
            if (status != 200) throw new IOException("The proxy answered " + status);
        }
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host, port, true);
        socket = tls;
        tls.setSoTimeout(CONNECT_MS);
        // The certificate must be for this server's name: a bare socket checks that only when asked to
        SSLParameters rules = tls.getSSLParameters();
        rules.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(rules);
        tls.startHandshake();
        byte[] key = new byte[16];
        random.nextBytes(key);
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
        OutputStream o = tls.getOutputStream();
        o.write(("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + Base64.encodeToString(key, Base64.NO_WRAP) + "\r\nSec-WebSocket-Version: 13\r\n"
                + "User-Agent: WiresayPractice/1.3 (Android)\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        o.flush();
        InputStream i = tls.getInputStream();
        int status = status(head(i));
        if (status != 101) {
            shut();
            throw new Refused(status);
        }
        tls.setSoTimeout(0);
        out = o;
        return new DataInputStream(i);
    }

    /** The lines before the empty one, read byte by byte so nothing after them is taken. */
    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int ends = 0;
        while (ends < 4) {
            int b = in.read();
            if (b < 0) throw new EOFException("Closed before an answer");
            head.write(b);
            ends = (b == '\r' && ends % 2 == 0) || (b == '\n' && ends % 2 == 1) ? ends + 1 : 0;
            if (head.size() > 16_384) throw new IOException("Answer too long");
        }
        return head.toString("ISO-8859-1");
    }

    private static int status(String head) throws IOException {
        String[] words = head.split("\r\n", 2)[0].split(" ");
        try {
            return Integer.parseInt(words[1]);
        } catch (RuntimeException e) {
            throw new IOException("Not an HTTP answer");
        }
    }

    void send(String text) throws IOException {
        frame(0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    /** One frame from the app: always masked, as the protocol asks of a client. */
    private synchronized void frame(int opcode, byte[] data) throws IOException {
        if (out == null) throw new IOException("Not connected");
        ByteArrayOutputStream f = new ByteArrayOutputStream(data.length + 14);
        f.write(0x80 | opcode);
        if (data.length < 126) {
            f.write(0x80 | data.length);
        } else if (data.length < 65536) {
            f.write(0x80 | 126);
            f.write(data.length >> 8);
            f.write(data.length);
        } else {
            f.write(0x80 | 127);
            for (int shift = 56; shift >= 0; shift -= 8) f.write((int) ((long) data.length >> shift));
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        f.write(mask);
        for (int i = 0; i < data.length; i++) f.write(data[i] ^ mask[i % 4]);
        out.write(f.toByteArray());
        out.flush();
    }

    /** The app leaves: nothing more is reported to the listener. */
    void close() {
        closed = true;
        new Thread(() -> {
            try { frame(0x8, new byte[]{0x03, (byte) 0xe8}); } catch (IOException ignored) { }
            shut();
        }).start();
    }

    private void shut() {
        Socket s = socket;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }

    static final class Refused extends IOException {
        final int status;

        Refused(int status) {
            super("The server answered " + status);
            this.status = status;
        }
    }
}
