package com.erika.stt;

import com.erika.Config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.function.Consumer;

/**
 * Minimal WebSocket client for the Sado streaming STT API
 * ({@code ws://host:7272/v1/stream?lang=ru&encoding=pcm_s16le&sample_rate=16000}),
 * implemented on a raw {@link java.net.Socket} so no new dependency is needed.
 *
 * <p>Client sends binary PCM16 chunks and {@code {"type":"end"}}; the server
 * replies with {@code ready}/{@code partial}/{@code sentence}/{@code final}/
 * {@code error} JSON text frames. A background reader thread feeds the
 * {@link StreamingRecognizer} callbacks; the utterance ends exactly like
 * Vosk: {@link #finish()} sends {@code end} and waits for {@code final}.
 */
public final class SadoClient implements StreamingRecognizer, AutoCloseable {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final java.net.Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final Thread reader;
    private final Object writeLock = new Object();
    private final Object stateLock = new Object();

    private volatile Consumer<String> onPartial;
    private volatile String currentPartial = "";
    private volatile String committed = "";
    private volatile String finalText;
    private volatile String error;
    private volatile boolean closed;

    private final java.util.concurrent.CountDownLatch readyLatch = new java.util.concurrent.CountDownLatch(1);
    private final java.util.concurrent.CountDownLatch finalLatch = new java.util.concurrent.CountDownLatch(1);

    private SadoClient(java.net.Socket socket) throws IOException {
        this.socket = socket;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
        this.reader = new Thread(this::readLoop, "sado-ws-reader");
        this.reader.setDaemon(true);
        this.reader.start();
    }

    /** Connects, does the HTTP Upgrade handshake and waits for {@code ready}. */
    public static SadoClient connect() throws Exception {
        String base = Config.sadoUrl();
        String lang = Config.sadoLang();
        String key = Config.sadoApiKey();
        URI http = URI.create(base);
        String host = http.getHost();
        int port = http.getPort() > 0 ? http.getPort() : (http.getScheme().equals("https") ? 443 : 80);
        StringBuilder path = new StringBuilder("/v1/stream")
                .append("?lang=").append(encode(lang))
                .append("&encoding=pcm_s16le&sample_rate=").append(Config.SAMPLE_RATE);
        if (key != null && !key.isBlank()) path.append("&token=").append(encode(key));

        java.net.Socket sock = new java.net.Socket();
        sock.connect(new InetSocketAddress(host, port), 5000);
        sock.setSoTimeout(10000);
        try {
            OutputStream o = sock.getOutputStream();
            byte[] nonce = new byte[16];
            RANDOM.nextBytes(nonce);
            String keyBytes = Base64.getEncoder().encodeToString(nonce);
            String req = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + ":" + port + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + keyBytes + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n\r\n";
            o.write(req.getBytes(StandardCharsets.ISO_8859_1));
            o.flush();

            InputStream i = sock.getInputStream();
            StringBuilder head = new StringBuilder();
            int b;
            while ((b = i.read()) != -1) {
                head.append((char) b);
                int n = head.length();
                if (n >= 4 && head.substring(n - 4).equals("\r\n\r\n")) break;
            }
            if (!head.toString().startsWith("HTTP/1.1 101")) {
                sock.close();
                throw new IOException("Sado handshake failed: " + head);
            }
        } catch (IOException e) {
            try { sock.close(); } catch (IOException ignored) { }
            throw e;
        }
        SadoClient client = new SadoClient(sock);
        if (!client.readyLatch.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
            client.close();
            throw new IOException("Sado: no 'ready' within 10s (" + base + ")");
        }
        if (client.error != null) {
            client.close();
            throw new IOException("Sado stream error: " + client.error);
        }
        sock.setSoTimeout(0);
        return client;
    }

    private static String encode(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override
    public void accept(byte[] chunk, Consumer<String> onPartial) {
        if (closed || chunk == null || chunk.length == 0) return;
        this.onPartial = onPartial;
        synchronized (writeLock) {
            if (closed) return;
            try { sendFrame(0x82, chunk); } catch (IOException ignored) { /* reader will report */ }
        }
    }

    @Override
    public String finish() {
        synchronized (writeLock) {
            if (!closed) {
                try { sendFrame(0x81, "{\"type\":\"end\"}".getBytes(StandardCharsets.UTF_8)); } catch (IOException ignored) { }
            }
        }
        try { finalLatch.await(5, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        String f = finalText;
        if (f != null) return f;
        String c = committed.trim();
        return c.isEmpty() ? currentPartial.trim() : c;
    }

    @Override
    public void close() {
        closed = true;
        synchronized (writeLock) {
            try { sendFrame(0x88, new byte[0]); } catch (IOException ignored) { }
            try { socket.close(); } catch (IOException ignored) { }
        }
        readyLatch.countDown();
        finalLatch.countDown();
    }

    /** Client frames must be masked (RFC 6455). */
    private void sendFrame(int header, byte[] payload) throws IOException {
        int len = payload.length;
        byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        byte[] frame = new byte[2 + (len < 126 ? 1 : len < 65536 ? 2 : 8) + 4 + len];
        int p = 0;
        frame[p++] = (byte) header;
        if (len < 126) {
            frame[p++] = (byte) (0x80 | len);
        } else if (len < 65536) {
            frame[p++] = (byte) (0x80 | 126);
            frame[p++] = (byte) (len >>> 8);
            frame[p++] = (byte) len;
        } else {
            frame[p++] = (byte) (0x80 | 127);
            for (int i = 7; i >= 0; i--) frame[p++] = (byte) (len >>> (i * 8));
        }
        System.arraycopy(mask, 0, frame, p, 4);
        p += 4;
        for (int i = 0; i < len; i++) frame[p++] = (byte) (payload[i] ^ mask[i % 4]);
        out.write(frame);
        out.flush();
    }

    private void readLoop() {
        try {
            while (!closed) {
                int b0 = in.read();
                if (b0 < 0) break;
                int b1 = in.read();
                if (b1 < 0) break;
                int opcode = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) {
                    int hi = in.read(), lo = in.read();
                    if (hi < 0 || lo < 0) break;
                    len = (hi << 8) | lo;
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        int v = in.read();
                        if (v < 0) break;
                        len = (len << 8) | v;
                    }
                }
                if ((b1 & 0x80) != 0) { // server frames are unmasked, but skip a mask if present
                    in.skipNBytes(4);
                }
                byte[] payload = new byte[(int) Math.min(len, Integer.MAX_VALUE)];
                int off = 0;
                while (off < payload.length) {
                    int r = in.read(payload, off, payload.length - off);
                    if (r < 0) { off = payload.length; break; }
                    off += r;
                }
                switch (opcode) {
                    case 0x8 -> { closed = true; return; }                 // close
                    case 0x9 -> { try { sendFrame(0x8A, payload); } catch (IOException ignored) { } } // ping -> pong
                    case 0x1, 0x0 -> handleText(new String(payload, StandardCharsets.UTF_8));
                    default -> { /* binary / other: ignore */ }
                }
            }
        } catch (IOException ignored) {
            // socket closed / connection dropped
        } finally {
            closed = true;
            readyLatch.countDown();
            finalLatch.countDown();
        }
    }

    private void handleText(String json) {
        String type = extractField(json, "type");
        if (type == null) return;
        switch (type) {
            case "ready" -> readyLatch.countDown();
            case "partial" -> {
                String t = extractField(json, "text");
                if (t != null) {
                    synchronized (stateLock) { currentPartial = t; }
                    Consumer<String> cb = onPartial;
                    if (cb != null && !t.isBlank()) cb.accept(displayText());
                }
            }
            case "sentence" -> {
                String t = extractField(json, "text");
                if (t != null && !t.isBlank()) {
                    synchronized (stateLock) {
                        committed = committed.isEmpty() ? t : committed + " " + t;
                        currentPartial = "";
                    }
                    Consumer<String> cb = onPartial;
                    if (cb != null) cb.accept(committed.trim());
                }
            }
            case "final" -> {
                String t = extractField(json, "text");
                finalText = t != null ? t : committed;
                finalLatch.countDown();
            }
            case "error" -> {
                error = extractField(json, "message");
                readyLatch.countDown();
                finalLatch.countDown();
            }
            default -> { /* language, eou: informational only */ }
        }
    }

    /** What to show: finalised sentences + latest partial (per Sado docs). */
    private String displayText() {
        synchronized (stateLock) {
            return committed.isEmpty() ? currentPartial
                    : (currentPartial.isBlank() ? committed : committed + " " + currentPartial);
        }
    }

    /** Minimal JSON string-field extraction (same approach as {@code SttService}). */
    private static String extractField(String json, String key) {
        int k = json.indexOf("\"" + key + "\"");
        if (k < 0) return null;
        int colon = json.indexOf(':', k + key.length() + 2);
        if (colon < 0) return "";
        int q1 = json.indexOf('"', colon + 1);
        if (q1 < 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = q1 + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char n = json.charAt(++i);
                sb.append(switch (n) {
                    case 'n' -> '\n'; case 't' -> '\t'; case 'r' -> '\r';
                    case 'u' -> {
                        int code = 0;
                        for (int j = 0; j < 4 && i + 1 < json.length(); j++) {
                            char h = json.charAt(++i);
                            int d = Character.digit(h, 16);
                            if (d < 0) break;
                            code = (code << 4) | d;
                        }
                        yield (char) code;
                    }
                    default -> n;
                });
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    /** Liveness check for the UI ping (HTTP /healthz). */
    public static boolean ping() {
        try {
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(3)).build();
            HttpResponse<String> r = http.send(
                    HttpRequest.newBuilder(URI.create(Config.sadoUrl() + "/healthz"))
                            .timeout(java.time.Duration.ofSeconds(3)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }
}
