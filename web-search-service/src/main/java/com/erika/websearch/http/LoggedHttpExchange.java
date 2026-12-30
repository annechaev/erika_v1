package com.erika.websearch.http;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import java.util.Map;

/** HttpExchange decorator recording status and response byte count without changing handler signatures. */
public final class LoggedHttpExchange extends HttpExchange {
    private final HttpExchange delegate;
    private volatile int status = -1;
    private volatile long bytesWritten = 0;

    public LoggedHttpExchange(HttpExchange delegate) {
        this.delegate = delegate;
    }

    public int getLoggedStatus() { return status; }
    public long getLoggedBytesWritten() { return bytesWritten; }

    @Override public void sendResponseHeaders(int rCode, long responseLength) throws IOException {
        status = rCode;
        delegate.sendResponseHeaders(rCode, responseLength);
    }

    @Override public OutputStream getResponseBody() {
        OutputStream body = delegate.getResponseBody();
        return new OutputStream() {
            @Override public void write(int b) throws IOException {
                body.write(b);
                bytesWritten++;
            }
            @Override public void write(byte[] b, int off, int len) throws IOException {
                body.write(b, off, len);
                bytesWritten += len;
            }
            @Override public void flush() throws IOException { body.flush(); }
            @Override public void close() throws IOException { body.close(); }
        };
    }

    @Override public InputStream getRequestBody() { return delegate.getRequestBody(); }
    @Override public Headers getRequestHeaders() { return delegate.getRequestHeaders(); }
    @Override public Headers getResponseHeaders() { return delegate.getResponseHeaders(); }
    @Override public URI getRequestURI() { return delegate.getRequestURI(); }
    @Override public String getRequestMethod() { return delegate.getRequestMethod(); }
    @Override public HttpContext getHttpContext() { return delegate.getHttpContext(); }
    @Override public void close() { delegate.close(); }
    @Override public InetSocketAddress getRemoteAddress() { return delegate.getRemoteAddress(); }
    @Override public InetSocketAddress getLocalAddress() { return delegate.getLocalAddress(); }
    @Override public String getProtocol() { return delegate.getProtocol(); }
    @Override public int getResponseCode() { return delegate.getResponseCode(); }
    @Override public HttpPrincipal getPrincipal() { return delegate.getPrincipal(); }
    @Override public void setStreams(InputStream i, OutputStream o) { delegate.setStreams(i, o); }
    @Override public Object getAttribute(String name) { return delegate.getAttribute(name); }
    @Override public void setAttribute(String name, Object value) { delegate.setAttribute(name, value); }
}
