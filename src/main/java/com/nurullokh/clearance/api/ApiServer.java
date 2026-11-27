package com.nurullokh.clearance.api;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.nurullokh.clearance.query.QueryService;
import com.nurullokh.clearance.query.UnknownUserException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A small JSON HTTP API on the JDK's built-in server (no web framework, which also keeps the
 * classpath free of Jetty version clashes with Hadoop).
 *
 * <pre>
 * GET /health
 * GET /users
 * GET /search?user=alice&amp;q=latency+spike&amp;limit=10
 * GET /phrase?user=bob&amp;q=salary+adjustment&amp;limit=10
 * GET /timeseries?user=carol&amp;from=2026-01-01T00:00:00Z&amp;to=2026-01-02T00:00:00Z&amp;department=HR
 * </pre>
 */
public final class ApiServer {

  @FunctionalInterface
  private interface Handler {
    Object handle(Map<String, String> params) throws Exception;
  }

  private static final int DEFAULT_LIMIT = 10;

  private final HttpServer server;
  private final ExecutorService executor = Executors.newFixedThreadPool(8);
  private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

  public ApiServer(QueryService queries, int port) throws IOException {
    server = HttpServer.create(new InetSocketAddress(port), 0);
    server.setExecutor(executor);

    route("/health", params -> Map.of("status", "ok"));
    route("/users", params -> queries.users());
    route(
        "/search",
        params -> queries.search(required(params, "user"), required(params, "q"), limit(params)));
    route(
        "/phrase",
        params -> queries.phrase(required(params, "user"), required(params, "q"), limit(params)));
    route(
        "/timeseries",
        params ->
            queries.timeSeries(
                required(params, "user"),
                instant(params, "from", "2026-01-01T00:00:00Z"),
                instant(params, "to", "2026-01-31T23:59:59Z"),
                params.get("department")));
  }

  public void start() {
    server.start();
  }

  public void stop() {
    server.stop(0);
    executor.shutdownNow();
  }

  public int port() {
    return server.getAddress().getPort();
  }

  private void route(String path, Handler handler) {
    server.createContext(
        path,
        exchange -> {
          try {
            if (!exchange.getRequestURI().getPath().equals(path)) {
              send(exchange, 404, error("not found"));
            } else if (!"GET".equals(exchange.getRequestMethod())) {
              send(exchange, 405, error("method not allowed"));
            } else {
              Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
              send(exchange, 200, handler.handle(params));
            }
          } catch (UnknownUserException e) {
            send(exchange, 403, error(e.getMessage()));
          } catch (IllegalArgumentException | DateTimeParseException e) {
            send(exchange, 400, error(e.getMessage()));
          } catch (Exception e) {
            e.printStackTrace();
            send(exchange, 500, error("internal error"));
          } finally {
            exchange.close();
          }
        });
  }

  private void send(HttpExchange exchange, int status, Object body) throws IOException {
    byte[] bytes = (gson.toJson(body) + "\n").getBytes(UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }

  private static Map<String, String> error(String message) {
    Map<String, String> body = new LinkedHashMap<>();
    body.put("error", message);
    return body;
  }

  static Map<String, String> parseQuery(String rawQuery) {
    Map<String, String> params = new HashMap<>();
    if (rawQuery == null || rawQuery.isEmpty()) {
      return params;
    }
    for (String pair : rawQuery.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), UTF_8);
      String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), UTF_8);
      params.put(key, value);
    }
    return params;
  }

  private static String required(Map<String, String> params, String name) {
    String value = params.get(name);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Missing required parameter: " + name);
    }
    return value;
  }

  private static int limit(Map<String, String> params) {
    String value = params.get("limit");
    if (value == null) {
      return DEFAULT_LIMIT;
    }
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("limit must be a number");
    }
  }

  private static Instant instant(Map<String, String> params, String name, String fallback) {
    return Instant.parse(params.getOrDefault(name, fallback));
  }
}
