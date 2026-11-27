package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.demo.application.DemoShop;
import cn.campusmarket.demo.desktop.DesktopDemoLauncher;
import cn.campusmarket.payment.infrastructure.PaymentWorkJob;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

class DesktopDemoFlowTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void runsCompleteZeroConfigEmbeddedDemoWorkflowAndSupportsReset(@TempDir Path tempDir)
            throws Exception {
        String dbPath = tempDir.resolve("desktop-demo").toAbsolutePath().toString();
        try (var app =
                DesktopDemoLauncher.startEmbeddedContext(
                        new String[] {"--campus.market.desktop.db-path=" + dbPath})) {
            int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
            String baseUrl = "http://127.0.0.1:" + port;

            var seller = client();
            post(seller, baseUrl + "/api/demo/viewer", Map.of("persona", "SELLER"));
            var admin = client();
            post(admin, baseUrl + "/api/demo/viewer", Map.of("persona", "ADMIN"));

            var buyer = client();
            assertEquals(200, get(buyer, baseUrl + "/api/status").statusCode());
            assertEquals(200, get(buyer, baseUrl + "/demo/index.html").statusCode());

            JsonNode seeded = JSON.readTree(get(buyer, baseUrl + "/api/demo/products").body());
            assertEquals(4, seeded.size());

            var submitted =
                    post(
                            seller,
                            baseUrl + "/api/demo/listings",
                            Map.ofEntries(
                                    Map.entry("title", "桌面演示直购耳机"),
                                    Map.entry("description", "无需卖方接受的线上演示商品"),
                                    Map.entry("category", "数码电子"),
                                    Map.entry("quantity", 2),
                                    Map.entry("type", "SALE"),
                                    Map.entry("unitPrice", 66.00),
                                    Map.entry("afterSale", "SUPPORTED"),
                                    Map.entry("confirmation", "SKIPPED"),
                                    Map.entry("payments", new String[] {"ONLINE"}),
                                    Map.entry("deliveries", new String[] {"MEETUP"}),
                                    Map.entry("acceptance", "SKIPPED")));
            assertEquals(200, submitted.statusCode());
            String productId = JSON.readTree(submitted.body()).get("id").asText();

            long pendingVersion =
                    JSON.readTree(get(admin, baseUrl + "/api/demo/products/" + productId).body())
                            .get("version")
                            .asLong();
            var approved =
                    post(
                            admin,
                            baseUrl + "/api/demo/listings/" + productId + "/review",
                            Map.of(
                                    "version",
                                    pendingVersion,
                                    "decision",
                                    Map.of("outcome", "APPROVED")));
            assertEquals(200, approved.statusCode());

            long publishedVersion =
                    JSON.readTree(get(buyer, baseUrl + "/api/demo/products/" + productId).body())
                            .get("version")
                            .asLong();
            var ordered =
                    post(
                            buyer,
                            baseUrl + "/api/demo/orders",
                            Map.of(
                                    "requestId",
                                    UUID.randomUUID().toString(),
                                    "productId",
                                    productId,
                                    "version",
                                    publishedVersion,
                                    "unitPrice",
                                    66.00,
                                    "quantity",
                                    1,
                                    "option",
                                    Map.of("payment", "ONLINE", "delivery", "MEETUP")));
            assertEquals(200, ordered.statusCode());
            var orderJson = JSON.readTree(ordered.body());
            String orderId = orderJson.get("order").get("id").asText();
            assertEquals("AWAITING_PAYMENT", orderJson.get("order").get("status").asText());

            var paid =
                    post(
                            buyer,
                            baseUrl + "/api/demo/orders/" + orderId + "/payment",
                            Map.of("succeeded", true));
            assertEquals("AWAITING_DELIVERY", JSON.readTree(paid.body()).get("order").get("status")
                    .asText());

            post(
                    seller,
                    baseUrl + "/api/demo/orders/" + orderId + "/step",
                    Map.of("step", "HAND_OVER", "version", 0));
            var completed =
                    post(
                            buyer,
                            baseUrl + "/api/demo/orders/" + orderId + "/step",
                            Map.of("step", "RECEIVE", "version", 0));
            assertEquals("COMPLETED", JSON.readTree(completed.body()).get("order").get("status")
                    .asText());

            app.getBean(PaymentWorkJob.class).processDueWork();
            var settled = JSON.readTree(get(buyer, baseUrl + "/api/demo/orders/" + orderId).body());
            assertEquals("SUCCEEDED", settled.get("payment").get("settlement").asText());
            assertTrue(settled.get("events").size() >= 4);

            app.getBean(DemoShop.class).resetDesktopDemoData();
            JsonNode afterReset = JSON.readTree(get(buyer, baseUrl + "/api/demo/products").body());
            assertEquals(4, afterReset.size());
            assertNotNull(afterReset.get(0).get("id"));
        }

        // Restarting against the same H2 file keeps the 4 seeded items idempotently.
        try (var restarted =
                DesktopDemoLauncher.startEmbeddedContext(
                        new String[] {"--campus.market.desktop.db-path=" + dbPath})) {
            int port = ((ServletWebServerApplicationContext) restarted).getWebServer().getPort();
            JsonNode afterRestart =
                    JSON.readTree(
                            get(client(), "http://127.0.0.1:" + port + "/api/demo/products")
                                    .body());
            assertEquals(4, afterRestart.size());
        }
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    private static HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> post(HttpClient client, String url, Object body)
            throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
