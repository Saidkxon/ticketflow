package com.ticketflow.booking;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for Identity's token endpoint and Payment's create-attempt endpoint in tests. It records what it receives
 * and can be told to answer with another status. One server is shared by all test classes; a test that changes the
 * answers calls {@link #reset()} first (and in its own cleanup, so the next test starts clean).
 */
public final class PaymentStandIn {

    /** One request that reached the stand-in. */
    public record Received(String path, String authorization, String idempotencyKey, String body) {
    }

    public static final String TOKEN = "stand-in-service-token";

    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static final AtomicInteger PAYMENT_STATUS = new AtomicInteger(202);
    private static final AtomicInteger TOKEN_STATUS = new AtomicInteger(200);
    private static final HttpServer SERVER = start();

    private PaymentStandIn() {
    }

    public static String uri() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    public static void reset() {
        RECEIVED.clear();
        PAYMENT_STATUS.set(202);
        TOKEN_STATUS.set(200);
    }

    /** The status that the create-attempt endpoint answers from now on (default 202). */
    public static void answerPaymentsWith(int status) {
        PAYMENT_STATUS.set(status);
    }

    /** The status that the token endpoint answers from now on (default 200). */
    public static void answerTokensWith(int status) {
        TOKEN_STATUS.set(status);
    }

    public static List<Received> attempts() {
        return RECEIVED.stream().filter(r -> r.path().equals("/internal/v1/payment-attempts")).toList();
    }

    public static List<Received> tokenRequests() {
        return RECEIVED.stream().filter(r -> r.path().equals("/internal/v1/service-tokens")).toList();
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/internal/v1/service-tokens", exchange -> {
                record(exchange);
                int status = TOKEN_STATUS.get();
                String body = status == 200
                        ? "{\"accessToken\":\"" + TOKEN + "\",\"tokenType\":\"Bearer\",\"expiresIn\":300}" : "{}";
                answer(exchange, status, body);
            });
            server.createContext("/internal/v1/payment-attempts", exchange -> {
                record(exchange);
                answer(exchange, PAYMENT_STATUS.get(), "{}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void record(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        RECEIVED.add(new Received(exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"), body));
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
