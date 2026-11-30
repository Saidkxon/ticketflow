package com.ticketflow.notification;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for Identity's token and contact endpoints in tests. It knows the users a test gives it, records what it
 * receives, and can be told to answer with another status. One server is shared by all test classes; a test that changes
 * the answers calls {@link #reset()} first (and in its cleanup).
 */
public final class IdentityStandIn {

    /** One request that reached the stand-in. */
    public record Received(String path, String authorization) {
    }

    public static final String TOKEN = "stand-in-service-token";

    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static final Map<UUID, String[]> USERS = new ConcurrentHashMap<>();
    private static final AtomicInteger CONTACT_STATUS = new AtomicInteger(0);
    private static final AtomicInteger TOKEN_STATUS = new AtomicInteger(200);
    private static final HttpServer SERVER = start();

    private IdentityStandIn() {
    }

    public static String uri() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    public static void reset() {
        RECEIVED.clear();
        CONTACT_STATUS.set(0);
        TOKEN_STATUS.set(200);
    }

    /** A user that Identity knows, with the address and the name it will give. */
    public static UUID user(String email, String displayName) {
        UUID id = UUID.randomUUID();
        USERS.put(id, new String[] {email, displayName});
        return id;
    }

    /** Makes the contact endpoint answer with this status for every user (0 = answer normally). */
    public static void answerContactsWith(int status) {
        CONTACT_STATUS.set(status);
    }

    /** The status that the token endpoint answers from now on (default 200). */
    public static void answerTokensWith(int status) {
        TOKEN_STATUS.set(status);
    }

    public static List<Received> contactRequests() {
        return RECEIVED.stream().filter(r -> r.path().endsWith("/contact")).toList();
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
            server.createContext("/internal/v1/users/", exchange -> {
                record(exchange);
                String[] parts = exchange.getRequestURI().getPath().split("/");
                int forced = CONTACT_STATUS.get();
                if (forced != 0) {
                    answer(exchange, forced, "{}");
                    return;
                }
                String[] user = null;
                try {
                    user = USERS.get(UUID.fromString(parts[4]));
                } catch (RuntimeException e) {
                    // not a UUID: unknown
                }
                if (user == null) {
                    answer(exchange, 404, "{\"code\":\"USER_NOT_FOUND\"}");
                } else {
                    answer(exchange, 200, "{\"userId\":\"" + parts[4] + "\",\"email\":\"" + user[0]
                            + "\",\"displayName\":\"" + user[1] + "\"}");
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void record(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        RECEIVED.add(new Received(exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization")));
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
