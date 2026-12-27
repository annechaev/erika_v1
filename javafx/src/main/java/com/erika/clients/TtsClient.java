package com.erika.clients;

import com.erika.Config;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Python TTS server client: NDJSON over TCP, address from Config (default localhost:9001).
 * Request:  {"type":"synthesize","text":"...","voice":"F","speed":1.0}
 * Response: a JSON line {"status":"ok","bytes":N,"sample_rate":24000} + exactly N bytes of PCM16.
 * One connection per request — simple and reliable; the server survives a Java restart.
 */
public final class TtsClient {

    public record AudioData(byte[] pcm, int sampleRate) {}

    public boolean ping() {
        try (Socket s = open()) {
            writeLine(s, "{\"type\":\"ping\"}");
            String header = readLine(s.getInputStream());
            return header != null && header.contains("\"status\"") && header.contains("\"ok\"");
        } catch (Exception e) {
            return false;
        }
    }

    public AudioData synthesize(String text) throws Exception {
        return synthesize(text, Map.of());
    }

    public AudioData synthesize(String text, Map<String, Object> params) throws Exception {
        StringBuilder req = new StringBuilder("{\"type\":\"synthesize\",\"text\":").append(json(text));
        for (Map.Entry<String, Object> e : params.entrySet()) {
            req.append(',').append(json(e.getKey())).append(':');
            Object v = e.getValue();
            req.append(v instanceof String ? json((String) v) : String.valueOf(v));
        }
        req.append('}');
        System.out.println("[tts] request: text length=" + text.length()
                + ", address=" + Config.ttsHost() + ":" + Config.ttsPort());
        try (Socket s = open()) {
            writeLine(s, req.toString());
            InputStream in = s.getInputStream();
            String header = readLine(in);
            if (header == null) throw new IllegalStateException("TTS server did not respond");
            if (header.contains("\"error\"")) {
                throw new IllegalStateException("TTS error: " + header);
            }
            int bytes = extractInt(header, "bytes", -1);
            int rate = extractInt(header, "sample_rate", 24000);
            if (bytes < 0) throw new IllegalStateException("Response has no bytes field: " + header);
            ByteArrayOutputStream out = new ByteArrayOutputStream(bytes);
            byte[] buf = new byte[8192];
            int left = bytes, n;
            while (left > 0 && (n = in.read(buf, 0, Math.min(buf.length, left))) > 0) {
                out.write(buf, 0, n);
                left -= n;
            }
            if (left != 0) throw new IllegalStateException("Incomplete TTS response: " + left + " bytes remaining");
            System.out.println("[tts] response received: PCM bytes=" + bytes + ", sample_rate=" + rate);
            return new AudioData(out.toByteArray(), rate);
        }
    }

    private Socket open() throws Exception {
        Socket s = new Socket();
        String host = Config.ttsHost();
        int port = Config.ttsPort();
        try {
            s.connect(new InetSocketAddress(host, port), 3000);
        } catch (java.net.ConnectException e) {
            throw new IllegalStateException(
                    "TTS server is unavailable: " + host + ":" + port
                            + " — start it with `docker compose up --build`"
                            + " (or python tts_server.py) and check the address: " + Config.ttsUrl(), e);
        }
        s.setSoTimeout(Config.ttsTimeoutMs());
        s.setTcpNoDelay(true);
        return s;
    }

    private static void writeLine(Socket s, String line) throws Exception {
        OutputStream out = s.getOutputStream();
        out.write(line.getBytes(StandardCharsets.UTF_8));
        out.write('\n');
        out.flush();
    }

    /** Line up to \n, byte by byte — so the buffer does not "over-read" the payload. */
    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
        }
        return buf.size() == 0 && c == -1 ? null : buf.toString(StandardCharsets.UTF_8);
    }

    public static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        return sb.append('"').toString();
    }

    private static int extractInt(String json, String key, int def) {
        String pat = "\"" + key + "\"";
        int k = json.indexOf(pat);
        if (k < 0) return def;
        int colon = json.indexOf(':', k + pat.length());
        if (colon < 0) return def;
        int i = colon + 1;
        while (i < json.length() && (json.charAt(i) == ' ' || json.charAt(i) == '\t')) i++;
        int j = i;
        if (j < json.length() && json.charAt(j) == '-') j++;
        while (j < json.length() && Character.isDigit(json.charAt(j))) j++;
        try { return Integer.parseInt(json.substring(i, j)); } catch (Exception e) { return def; }
    }
}
