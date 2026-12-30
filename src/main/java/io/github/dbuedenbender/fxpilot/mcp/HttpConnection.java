/*
 * Copyright 2026 FxPilot contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.dbuedenbender.fxpilot.mcp;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * One TCP connection to an endpoint. {@code java.net.http.HttpClient} chooses the connection of each request
 * itself, so a proof of identity on one request says nothing about the process that receives the next one. Here
 * both travel over the same connection, which cannot change its peer.
 */
final class HttpConnection implements Closeable {

    /** Requests and responses on one connection. */
    interface Conversation<T> {
        T run(HttpConnection connection) throws Exception;
    }

    static final class Answer {
        final int status;
        final byte[] body;

        Answer(int status, byte[] body) {
            this.status = status;
            this.body = body;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private static final int CONNECT_TIMEOUT_MS = 3_000;
    private static final int MAX_LINE = 64 * 1024;
    private static final int MAX_HEADERS = 200;

    private final URI base;
    private final Socket plain;
    private Socket socket;
    private InputStream in;

    private HttpConnection(URI base) {
        this.base = base;
        this.plain = new Socket(Proxy.NO_PROXY);
        this.socket = plain;
    }

    /**
     * Runs the conversation on its own thread, because blocking socket calls ignore interrupts: a cancelled call
     * or the timeout closes the socket, which ends them.
     */
    static <T> T converse(String base, Duration timeout, Conversation<T> conversation) throws Exception {
        HttpConnection connection = new HttpConnection(URI.create(base));
        FutureTask<T> task = new FutureTask<>(() -> {
            connection.connect();
            return conversation.run(connection);
        });
        Thread thread = new Thread(task, "fxpilot-request");
        thread.setDaemon(true);
        thread.start();
        try {
            return task.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new HttpTimeoutException("request timed out after " + timeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw e;
        } finally {
            connection.close();
        }
    }

    private void connect() throws IOException {
        String host = base.getHost();
        if (host == null) {
            throw new IOException("no host in " + base);
        }
        String address = host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
        plain.setTcpNoDelay(true);
        plain.connect(new InetSocketAddress(address, EndpointClient.port(base)), CONNECT_TIMEOUT_MS);
        if ("https".equalsIgnoreCase(base.getScheme())) {
            SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(plain, address, EndpointClient.port(base), true);
            SSLParameters parameters = tls.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(parameters);
            tls.startHandshake();
            socket = tls;
        }
        in = new BufferedInputStream(socket.getInputStream());
    }

    Answer exchange(String method, String target, Map<String, String> headers, byte[] body, int maxBody) throws IOException {
        StringBuilder head = new StringBuilder(method).append(' ')
                .append(base.getRawPath() == null ? "" : base.getRawPath()).append(target).append(" HTTP/1.1\r\n")
                .append("Host: ").append(base.getHost());
        if (base.getPort() >= 0) {
            head.append(':').append(base.getPort());
        }
        head.append("\r\n");
        for (Map.Entry<String, String> h : headers.entrySet()) {
            if (h.getValue().chars().anyMatch(c -> c < 0x20 || c > 0x7e)) {
                throw new IOException("header " + h.getKey() + " holds characters HTTP does not allow");
            }
            head.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        }
        if (body != null) {
            head.append("Content-Length: ").append(body.length).append("\r\n");
        }
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.writeBytes(head.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
        if (body != null) {
            request.writeBytes(body);
        }
        socket.getOutputStream().write(request.toByteArray());
        socket.getOutputStream().flush();
        return answer(maxBody);
    }

    private Answer answer(int maxBody) throws IOException {
        String[] status = line().split(" ", 3);
        if (status.length < 2 || !status[0].startsWith("HTTP/1.")) {
            throw new IOException("not an HTTP response");
        }
        long length = -1;
        boolean chunked = false;
        int headers = 0;
        for (String line = line(); !line.isEmpty(); line = line()) {
            if (++headers > MAX_HEADERS) {
                throw new IOException("too many response headers");
            }
            int colon = line.indexOf(':');
            String name = colon < 0 ? "" : line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            if ("content-length".equals(name)) {
                length = number(value, 10);
            } else if ("transfer-encoding".equals(name)) {
                chunked = value.toLowerCase(Locale.ROOT).endsWith("chunked");
            }
        }
        return new Answer((int) number(status[1], 10), chunked ? chunks(maxBody) : body(length, maxBody));
    }

    private byte[] body(long length, int maxBody) throws IOException {
        if (length > maxBody) {
            throw new IOException("response larger than " + maxBody + " bytes");
        }
        byte[] body = in.readNBytes(length < 0 ? maxBody : (int) length);
        if (length >= 0 && body.length < length) {
            throw new EOFException("connection closed within the response");
        }
        return body;
    }

    private byte[] chunks(int maxBody) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            long size = number(line().split(";", 2)[0].trim(), 16);
            if (size == 0) {
                while (!line().isEmpty()) {
                    // trailers
                }
                return body.toByteArray();
            }
            body.writeBytes(body(size, maxBody - body.size()));
            line();
        }
    }

    private static long number(String text, int radix) throws IOException {
        try {
            long n = Long.parseLong(text, radix);
            if (n >= 0) {
                return n;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new IOException("malformed HTTP response");
    }

    private String line() throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int c = in.read(); c != '\n'; c = in.read()) {
            if (c < 0) {
                throw new EOFException("connection closed before the response was complete");
            }
            if (line.size() >= MAX_LINE) {
                throw new IOException("response header line too long");
            }
            line.write(c);
        }
        String text = new String(line.toByteArray(), StandardCharsets.ISO_8859_1);
        return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
    }

    @Override
    public void close() {
        try {
            plain.close();
        } catch (IOException e) {
            // nothing left to release
        }
    }
}
