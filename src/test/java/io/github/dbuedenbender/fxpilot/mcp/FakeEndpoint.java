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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * An endpoint with scripted answers that has no token and keeps the requests it got
 * ("GET /node?selector=x"). While it is open the client accepts endpoints without a token.
 */
final class FakeEndpoint implements AutoCloseable {

    static final class Answer {
        final int status;
        final byte[] body;

        Answer(int status, byte[] body) {
            this.status = status;
            this.body = body;
        }
    }

    final List<String> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    FakeEndpoint(Function<String, Answer> script) throws IOException {
        System.setProperty("fxpilot.token", "none");
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-endpoint");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", ex -> answer(ex, script));
        server.start();
    }

    private void answer(HttpExchange ex, Function<String, Answer> script) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String request = ex.getRequestMethod() + " " + ex.getRequestURI() + (body.isEmpty() ? "" : " " + body);
        requests.add(request);
        Answer answer = script.apply(request);
        ex.sendResponseHeaders(answer.status, answer.body.length);
        ex.getResponseBody().write(answer.body);
        ex.close();
    }

    static Answer ok(String json) {
        return new Answer(200, json.getBytes(StandardCharsets.UTF_8));
    }

    static Answer error(int status, String code) {
        return new Answer(status, ("{\"error\":\"scripted\",\"code\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    int port() {
        return server.getAddress().getPort();
    }

    long count(String prefix) {
        return requests.stream().filter(r -> r.startsWith(prefix)).count();
    }

    @Override
    public void close() {
        server.stop(0);
        System.clearProperty("fxpilot.token");
    }
}
