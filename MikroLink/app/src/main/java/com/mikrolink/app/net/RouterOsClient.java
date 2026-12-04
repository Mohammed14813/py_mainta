package com.mikrolink.app.net;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Minimal RouterOS API client (plain Java sockets, no external libraries).
 * Not thread-safe: use from a single background thread. Never call on the main thread.
 */
public class RouterOsClient {
    private static final int READ_TIMEOUT_MS = 10_000;

    private Socket socket;
    private DataInputStream in;
    private OutputStream out;

    public boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    public void connect(String host, int port, boolean useTls, boolean trustAllCertificates,
                        int connectTimeoutMs) throws RouterOsException.Connection {
        close();
        try {
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            raw.setSoTimeout(READ_TIMEOUT_MS);
            raw.setTcpNoDelay(true);
            if (useTls) {
                SSLSocketFactory factory = trustAllCertificates
                        ? trustAllFactory()
                        : (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket ssl = (SSLSocket) factory.createSocket(raw, host, port, true);
                ssl.startHandshake();
                socket = ssl;
            } else {
                socket = raw;
            }
            in = new DataInputStream(socket.getInputStream());
            out = socket.getOutputStream();
        } catch (SocketTimeoutException e) {
            close();
            throw new RouterOsException.Connection(RouterOsException.Connection.Kind.TIMEOUT, "timeout", e);
        } catch (UnknownHostException e) {
            close();
            throw new RouterOsException.Connection(RouterOsException.Connection.Kind.UNKNOWN_HOST, "unknown host", e);
        } catch (ConnectException | NoRouteToHostException e) {
            close();
            throw new RouterOsException.Connection(RouterOsException.Connection.Kind.REFUSED, "refused", e);
        } catch (SSLException e) {
            close();
            throw new RouterOsException.Connection(RouterOsException.Connection.Kind.TLS, "tls", e);
        } catch (IOException e) {
            close();
            throw new RouterOsException.Connection(RouterOsException.Connection.Kind.OTHER,
                    String.valueOf(e.getMessage()), e);
        }
    }

    /**
     * SECURITY WARNING: accepts ANY certificate (MikroTik certificates are self-signed).
     * The device identity is NOT verified. Only enable by explicit user choice on a trusted network.
     */
    private static SSLSocketFactory trustAllFactory() throws SSLException {
        try {
            TrustManager[] tm = new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) { }
                public void checkServerTrusted(X509Certificate[] c, String a) { }
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }};
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tm, new SecureRandom());
            return ctx.getSocketFactory();
        } catch (Exception e) {
            throw new SSLException(e);
        }
    }

    /** Logs in. Tries the modern method (RouterOS 6.43+), falls back to MD5 challenge-response. */
    public void login(String username, String password) throws RouterOsException {
        List<Map<String, String>> res;
        try {
            res = execute("/login", "=name=" + username, "=password=" + password);
        } catch (RouterOsException.Trap t) {
            throw new RouterOsException.Auth("bad credentials");
        }
        // Old RouterOS answers the first /login with a challenge instead of finishing.
        String challenge = null;
        for (Map<String, String> m : res) {
            if (m.containsKey("ret")) challenge = m.get("ret");
        }
        if (challenge != null) {
            try {
                byte[] chal = hexToBytes(challenge);
                MessageDigest md = MessageDigest.getInstance("MD5");
                md.update((byte) 0);
                md.update(password.getBytes(StandardCharsets.UTF_8));
                md.update(chal);
                String response = "00" + bytesToHex(md.digest());
                execute("/login", "=name=" + username, "=response=" + response);
            } catch (RouterOsException.Trap t) {
                throw new RouterOsException.Auth("bad credentials");
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new RouterOsException("MD5 unavailable", e);
            }
        }
    }

    /** Sends a command; params look like "=name=value" or "?key=value". Returns the !re replies. */
    public List<Map<String, String>> execute(String command, String... params) throws RouterOsException {
        ensureOpen();
        try {
            writeWord(command);
            for (String p : params) writeWord(p);
            writeWord("");
            out.flush();

            List<Map<String, String>> result = new ArrayList<>();
            String trapMessage = null;
            while (true) {
                String type = readWord();
                if (type == null) throw new EOFException("connection closed");
                Map<String, String> attrs = new LinkedHashMap<>();
                while (true) {
                    String w = readWord();
                    if (w == null) throw new EOFException("connection closed");
                    if (w.isEmpty()) break;
                    parseAttr(w, attrs);
                }
                switch (type) {
                    case "!re": result.add(attrs); break;
                    case "!trap": trapMessage = attrs.containsKey("message") ? attrs.get("message") : "trap"; break;
                    case "!fatal": close(); throw new RouterOsException("fatal: " + attrs);
                    case "!done":
                        if (!attrs.isEmpty()) result.add(attrs); // e.g. =ret=... from /login
                        if (trapMessage != null) throw new RouterOsException.Trap(trapMessage);
                        return result;
                    default: break;
                }
            }
        } catch (IOException e) {
            close();
            throw new RouterOsException.Connection(
                    e instanceof SocketTimeoutException
                            ? RouterOsException.Connection.Kind.TIMEOUT
                            : RouterOsException.Connection.Kind.OTHER,
                    String.valueOf(e.getMessage()), e);
        }
    }

    public void close() {
        try { if (socket != null) socket.close(); } catch (IOException ignored) { }
        socket = null; in = null; out = null;
    }

    // ---- protocol internals ----

    private void ensureOpen() throws RouterOsException.Connection {
        if (!isConnected()) {
            throw new RouterOsException.Connection(RouterOsException.Connection.Kind.OTHER, "not connected", null);
        }
    }

    private static void parseAttr(String w, Map<String, String> into) {
        if (w.startsWith("=")) {
            int eq = w.indexOf('=', 1);
            if (eq > 0) into.put(w.substring(1, eq), w.substring(eq + 1));
            else into.put(w.substring(1), "");
        } else if (w.startsWith(".tag=")) {
            into.put(".tag", w.substring(5));
        }
    }

    private void writeWord(String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        writeLength(b.length);
        out.write(b);
    }

    private void writeLength(int len) throws IOException {
        if (len < 0x80) {
            out.write(len);
        } else if (len < 0x4000) {
            len |= 0x8000;
            out.write((len >> 8) & 0xFF); out.write(len & 0xFF);
        } else if (len < 0x200000) {
            len |= 0xC00000;
            out.write((len >> 16) & 0xFF); out.write((len >> 8) & 0xFF); out.write(len & 0xFF);
        } else if (len < 0x10000000) {
            len |= 0xE0000000;
            out.write((len >>> 24) & 0xFF); out.write((len >> 16) & 0xFF);
            out.write((len >> 8) & 0xFF); out.write(len & 0xFF);
        } else {
            out.write(0xF0);
            out.write((len >>> 24) & 0xFF); out.write((len >> 16) & 0xFF);
            out.write((len >> 8) & 0xFF); out.write(len & 0xFF);
        }
    }

    private int readLength() throws IOException {
        int b = in.readUnsignedByte();
        if ((b & 0x80) == 0) return b;
        if ((b & 0xC0) == 0x80) return ((b & 0x3F) << 8) | in.readUnsignedByte();
        if ((b & 0xE0) == 0xC0) {
            int b2 = in.readUnsignedByte(), b3 = in.readUnsignedByte();
            return ((b & 0x1F) << 16) | (b2 << 8) | b3;
        }
        if ((b & 0xF0) == 0xE0) {
            int b2 = in.readUnsignedByte(), b3 = in.readUnsignedByte(), b4 = in.readUnsignedByte();
            return ((b & 0x0F) << 24) | (b2 << 16) | (b3 << 8) | b4;
        }
        if (b == 0xF0) return in.readInt();
        throw new IOException("bad length prefix");
    }

    private String readWord() throws IOException {
        int len = readLength();
        if (len == 0) return "";
        if (len > 4 * 1024 * 1024) throw new IOException("word too large");
        byte[] buf = new byte[len];
        in.readFully(buf);
        return new String(buf, StandardCharsets.UTF_8);
    }

    private static byte[] hexToBytes(String hex) {
        byte[] r = new byte[hex.length() / 2];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return r;
    }

    private static String bytesToHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
