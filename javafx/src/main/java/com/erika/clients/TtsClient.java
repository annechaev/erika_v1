package com.erika.clients;

import com.erika.config.ErikaProperties;

import com.erika.dto.JsonConfig;
import com.erika.dto.TtsDtos;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
    private static final ObjectMapper JSON = JsonConfig.mapper();

    public record AudioData(byte[] pcm, int sampleRate) {}

    public boolean ping() {
        try (Socket s = open()) {
            writeLine(s, JSON.writeValueAsString(new TtsDtos.PingRequest()));
            String header = readLine(s.getInputStream());
            if (header == null) return false;
            try { return JSON.readValue(header, TtsDtos.Response.class).ok(); } catch (Exception e) { return false; }
        } catch (Exception e) {
            return false;
        }
    }

    public AudioData synthesize(String text) throws Exception {
        return synthesize(text, Map.of());
    }

    public AudioData synthesize(String text, Map<String, Object> params) throws Exception {
        String req;
        try {
            LinkedHashMap<String, Object> m = new LinkedHashMap<>();
            m.put("type", "synthesize"); m.put("text", text);
            for (Map.Entry<String, Object> e : params.entrySet()) m.put(e.getKey(), e.getValue());
            req = JSON.writeValueAsString(m);
        } catch (JsonProcessingException e) { throw new IOException("Failed to serialize TTS request", e); }
        System.out.println("[tts] request: text length=" + text.length()
                + ", address=" + ErikaProperties.ttsHost() + ":" + ErikaProperties.ttsPort());
        try (Socket s = open()) {
            writeLine(s, req);
            InputStream in = s.getInputStream();
            String header = readLine(in);
            if (header == null) throw new IllegalStateException("TTS server did not respond");
            TtsDtos.Response resp;
            try { resp = JSON.readValue(header, TtsDtos.Response.class); }
            catch (JsonProcessingException e) { throw new IllegalStateException("TTS response parse failed: " + e.getMessage() + " body=" + truncate(header), e); }
            if (resp.error() != null || !resp.ok()) throw new IllegalStateException("TTS error: " + resp);
            int bytes = resp.bytes();
            int rate = resp.sample_rate() > 0 ? resp.sample_rate() : 24000;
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
        String host = ErikaProperties.ttsHost();
        int port = ErikaProperties.ttsPort();
        try {
            s.connect(new InetSocketAddress(host, port), 3000);
        } catch (java.net.ConnectException e) {
            throw new IllegalStateException(
                    "TTS server is unavailable: " + host + ":" + port
                            + " — start it with `docker compose up --build`"
                            + " (or python tts_server.py) and check the address: " + ErikaProperties.ttsUrl(), e);
        }
        s.setSoTimeout(ErikaProperties.INSTANCE.tts.timeoutMs);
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

    private static String truncate(String s) { return s.length() <= 200 ? s : s.substring(0, 200) + "..."; }
}
