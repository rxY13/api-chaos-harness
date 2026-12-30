package lab;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;


/** One session per run. Only the built-in routes can be invoked. */
final class LocalApi implements AutoCloseable {
    private final ObjectMapper json;
    private final int port;
    private final HttpClient client = HttpClient.newBuilder()
        .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER)
        .cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(2)).build();
    private String token = "initial";

    LocalApi(ObjectMapper json, int port) {
        if (!LoopbackGuard.allowed("127.0.0.1:"+port,port)) throw new IllegalArgumentException();
        this.json = json;
        this.port = port;
    }

    void isolation(ObjectNode row) throws Exception {
        try (var other = new LocalApi(json,port)) {
            other.check("login",null,row.objectNode(),200,row.objectNode());
            String saved = other.token;
            if (saved.equals(token)) throw new IllegalStateException("token isolation");
            try {
                other.token = token;
                other.call("summary",null,row.objectNode(),row);
                if (row.path("status").asInt()!=403) throw new IllegalStateException("isolation");
                row.put("ok",true);
            } finally {
                other.token = saved;
            }
        }
    }

    static byte[] bounded(java.io.InputStream stream) throws java.io.IOException {
        try (stream) {
            byte[] bytes = stream.readNBytes(262145);
            if (bytes.length>262144) throw new java.io.IOException("response limit");
            return bytes;
        }
    }

    JsonNode call(String action, String id, JsonNode body, ObjectNode row) throws Exception {
        String path = switch (action) {
            case "login", "summary", "logout" -> "/demo/" + action;
            case "create" -> "/demo/orders";
            case "approve" -> "/demo/orders/" + UUID.fromString(id) + "/approve";
            default -> throw new IllegalArgumentException();
        };
        row.put("path", path).put("method","POST");
        var request = row.putObject("request");
        if (body.has("units")) {
            if (body.path("units").isInt()) request.set("units",body.get("units"));
            else request.put("units","非整数");
        }
        if (body.has("label")) request.put("labelLength",body.path("label").asText().codePointCount(0,body.path("label").asText().length()));
        var req = HttpRequest.newBuilder(new URI("http",null,"127.0.0.1",port,path,null,null))
            .timeout(Duration.ofSeconds(3)).header("Content-Type","application/json")
            .header("X-CSRF",token).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        long start = System.nanoTime();
        var res = client.send(req,HttpResponse.BodyHandlers.ofInputStream());
        byte[] bytes = bounded(res.body());
        long ns = System.nanoTime()-start;
        String header = res.headers().firstValue("X-Contract").orElse("");
        row.put("ms",Math.round(ns/10000.0)/100.0).put("ns",ns).put("status",res.statusCode())
            .put("header",header.equals("v1") ? "v1" : header.isEmpty() ? "" : "unexpected");
        JsonNode data = json.readTree(bytes);
        var safe = row.putObject("response");
        for (String key : List.of("stock","approved","sold","pending"))
            if (data.path(key).isInt()) safe.set(key,data.get(key));
        String state = data.path("state").asText();
        if (Set.of("PENDING","APPROVED","UNKNOWN","INVALID").contains(state)) safe.put("state",state);
        if (data.has("id") && !data.path("id").asText().isEmpty())
            safe.put("id",UUID.fromString(data.path("id").asText()).toString());
        if (action.equals("login")) token = UUID.fromString(data.path("csrf").asText()).toString();
        return safe;
    }

    void check(String action,String id,JsonNode body,int status,ObjectNode row) throws Exception {
        row.put("expectedStatus",status);
        call(action,id,body,row);
        Sanitizer.compare(row,"status",IntNode.valueOf(status),row.get("status"));
        Sanitizer.compare(row,"header",TextNode.valueOf("v1"),row.get("header"));
        if (row.has("mismatches"))
            throw new IllegalStateException("contract");
    }

    public void close() {
        try {
            if (!token.equals("initial") && !Thread.currentThread().isInterrupted())
                call("logout",null,json.createObjectNode(),json.createObjectNode());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // The servlet session also has a short expiry.
        } finally {
            client.shutdownNow();
            try {
                client.awaitTermination(Duration.ofSeconds(2));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
