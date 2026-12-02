package com.fakepay;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** 티핑 콜백 수신 서버 대역. 받은 본문·서명을 모아 두고, 처음 N번은 500으로 답하게 할 수 있다. */
final class CallbackReceiver {

    record Received(String body, String signature) {
    }

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger failFirst = new AtomicInteger();

    private CallbackReceiver(HttpServer server) {
        this.server = server;
        server.createContext("/api/pg/callback", ex -> {
            byte[] body = ex.getRequestBody().readAllBytes();
            received.add(new Received(new String(body, StandardCharsets.UTF_8),
                    ex.getRequestHeaders().getFirst("X-Signature")));
            boolean fail = failFirst.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
            byte[] resp = "{\"success\":true}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(fail ? 500 : 200, resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
    }

    static CallbackReceiver start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            CallbackReceiver r = new CallbackReceiver(s);
            s.start();
            return r;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort() + "/api/pg/callback";
    }

    void reset() {
        received.clear();
        failFirst.set(0);
    }

    void failNext(int times) {
        failFirst.set(times);
    }

    List<Received> received() {
        return received;
    }

    /** 콜백이 count개 이상 올 때까지 기다린다(재전송 시험용). */
    List<Received> await(int count, long timeoutMs) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMs;
        while (received.size() < count && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        return received;
    }
}
