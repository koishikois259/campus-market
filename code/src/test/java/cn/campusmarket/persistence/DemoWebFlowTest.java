package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.payment.infrastructure.PaymentWorkJob;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(
        named = "CAMPUS_MARKET_DEMO_DB_URL",
        matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_demo")
class DemoWebFlowTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private ConfigurableApplicationContext app;
    private String baseUrl;

    @BeforeEach
    void startDemoServer() {
        app = startDemoApp(System.getenv("CAMPUS_MARKET_DEMO_DB_URL"));
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        baseUrl = "http://127.0.0.1:" + port;
    }

    @AfterEach
    void stopDemoServer() {
        if (app != null && app.isActive()) {
            try {
                resetDemoData(app.getBean(JdbcTemplate.class));
            } finally {
                app.close();
            }
        }
    }

    @Test
    void servesStatusStaticDemoRedirectsAndRejectsNonDemoSchema() throws Exception {
        var client = client();

        var status = get(client, "/api/status");
        assertEquals(200, status.statusCode());
        var statusBody = JSON.readTree(status.body());
        assertEquals("campus-market", statusBody.get("application").asText());
        assertEquals("UP", statusBody.get("status").asText());

        var rootRedirect = get(client, "/");
        assertEquals(302, rootRedirect.statusCode());
        String rootLocation = rootRedirect.headers().firstValue("Location").orElse("");
        assertTrue(rootLocation.endsWith("/demo/index.html"));

        var demoRedirect = get(client, "/demo");
        assertEquals(302, demoRedirect.statusCode());
        String demoLocation = demoRedirect.headers().firstValue("Location").orElse("");
        assertTrue(demoLocation.endsWith("/demo/index.html"));

        assertEquals(200, get(client, "/demo/index.html").statusCode());
        assertEquals(200, get(client, "/demo/app.js").statusCode());
        assertEquals(200, get(client, "/demo/market.css").statusCode());
        assertEquals(200, get(client, "/demo/images/book.svg").statusCode());

        String testDbUrl = System.getenv("CAMPUS_MARKET_TEST_DB_URL");
        if (testDbUrl != null && !testDbUrl.isBlank()) {
            assertThrows(RuntimeException.class, () -> startDemoApp(testDbUrl).close());
        }
    }

    @Test
    void isolatesPersonaSessionsSeedsIdempotentlyAndMapsInvalidRequestsToProblemDetail()
            throws Exception {
        var firstSession = client();

        var initial = JSON.readTree(get(firstSession, "/api/demo/viewer").body());
        assertEquals("BUYER", initial.get("persona").asText());

        var switched = post(firstSession, "/api/demo/viewer", Map.of("persona", "SELLER"));
        assertEquals(200, switched.statusCode());
        assertEquals("SELLER", JSON.readTree(switched.body()).get("persona").asText());
        var secondSession = client();
        assertEquals(
                "BUYER", JSON.readTree(get(secondSession, "/api/demo/viewer").body())
                        .get("persona").asText());

        var badPersona = post(firstSession, "/api/demo/viewer", Map.of());
        assertEquals(400, badPersona.statusCode());
        assertTrue(JSON.readTree(badPersona.body()).has("detail"));

        var badUuid = get(firstSession, "/api/demo/products/not-a-uuid");
        assertEquals(400, badUuid.statusCode());
        assertTrue(JSON.readTree(badUuid.body()).has("detail"));

        var badOffset = get(firstSession, "/api/demo/products?offset=abc");
        assertEquals(400, badOffset.statusCode());
        assertTrue(JSON.readTree(badOffset.body()).has("detail"));

        var badPriceRange = get(firstSession, "/api/demo/products?minPrice=50&maxPrice=10");
        assertEquals(400, badPriceRange.statusCode());
        assertTrue(JSON.readTree(badPriceRange.body()).has("detail"));

        var missingProduct = get(firstSession, "/api/demo/products/" + UUID.randomUUID());
        assertEquals(404, missingProduct.statusCode());
        assertTrue(JSON.readTree(missingProduct.body()).has("detail"));

        var seeded = JSON.readTree(get(firstSession, "/api/demo/products").body());
        assertEquals(4, seeded.size());

        // Restarting the demo server should not duplicate seeded products.
        app.close();
        app = startDemoApp(System.getenv("CAMPUS_MARKET_DEMO_DB_URL"));
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        baseUrl = "http://127.0.0.1:" + port;
        var afterRestart = JSON.readTree(get(client(), "/api/demo/products").body());
        assertEquals(4, afterRestart.size());
    }

    @Test
    void enforcesListingSubmissionReviewApprovalRejectionAndStaleVersionConflict()
            throws Exception {
        var buyer = client();
        var seller = client();
        var admin = client();
        post(seller, "/api/demo/viewer", Map.of("persona", "SELLER"));
        post(admin, "/api/demo/viewer", Map.of("persona", "ADMIN"));

        var payload =
                Map.ofEntries(
                        Map.entry("title", "测试直购台灯"),
                        Map.entry("description", "无需卖方接受的线上直购商品"),
                        Map.entry("category", "生活用品"),
                        Map.entry("quantity", 2),
                        Map.entry("type", "SALE"),
                        Map.entry("unitPrice", 32.50),
                        Map.entry("afterSale", "SUPPORTED"),
                        Map.entry("confirmation", "SKIPPED"),
                        Map.entry("payments", new String[] {"ONLINE", "IN_PERSON"}),
                        Map.entry("deliveries", new String[] {"MEETUP"}),
                        Map.entry("acceptance", "SKIPPED"));

        var forbiddenSubmit = post(buyer, "/api/demo/listings", payload);
        assertEquals(403, forbiddenSubmit.statusCode());
        assertTrue(JSON.readTree(forbiddenSubmit.body()).has("detail"));
        assertEquals(403, get(buyer, "/api/demo/listings/review-queue").statusCode());

        var nullElementJson =
                """
                {"title":"坏数据","description":"测试","category":"生活用品","quantity":1,
                 "type":"SALE","unitPrice":10,"afterSale":"SUPPORTED","confirmation":"SKIPPED",
                 "payments":["ONLINE",null],"deliveries":["MEETUP"],"acceptance":"SKIPPED"}
                """;
        var badPayments = postRaw(seller, "/api/demo/listings", nullElementJson);
        assertEquals(400, badPayments.statusCode());
        assertTrue(JSON.readTree(badPayments.body()).has("detail"));

        var rejectedSubmit = post(seller, "/api/demo/listings", payload);
        String rejectedId = JSON.readTree(rejectedSubmit.body()).get("id").asText();
        long rejectedVersion =
                JSON.readTree(get(admin, "/api/demo/products/" + rejectedId).body())
                        .get("version")
                        .asLong();
        var rejectedReview =
                post(
                        admin,
                        "/api/demo/listings/" + rejectedId + "/review",
                        Map.of(
                                "version",
                                rejectedVersion,
                                "decision",
                                Map.of("outcome", "REJECTED", "reason", "请补充详细说明")));
        assertEquals(200, rejectedReview.statusCode());
        assertEquals("DRAFT", JSON.readTree(rejectedReview.body()).get("status").asText());

        var submitted = post(seller, "/api/demo/listings", payload);
        assertEquals(200, submitted.statusCode());
        var created = JSON.readTree(submitted.body());
        String productId = created.get("id").asText();
        assertEquals("PENDING_REVIEW", created.get("status").asText());
        assertEquals(404, get(buyer, "/api/demo/products/" + productId).statusCode());

        var queue = JSON.readTree(get(admin, "/api/demo/listings/review-queue").body());
        assertTrue(queue.toString().contains(productId));
        long pendingVersion =
                JSON.readTree(get(admin, "/api/demo/products/" + productId).body())
                        .get("version")
                        .asLong();

        var approved =
                post(
                        admin,
                        "/api/demo/listings/" + productId + "/review",
                        Map.of(
                                "version",
                                pendingVersion,
                                "decision",
                                Map.of("outcome", "APPROVED")));
        assertEquals(200, approved.statusCode());
        assertEquals("PUBLISHED", JSON.readTree(approved.body()).get("status").asText());

        var staleConflict =
                post(
                        admin,
                        "/api/demo/listings/" + productId + "/review",
                        Map.of(
                                "version",
                                pendingVersion,
                                "decision",
                                Map.of("outcome", "APPROVED")));
        assertEquals(409, staleConflict.statusCode());
        assertTrue(JSON.readTree(staleConflict.body()).has("detail"));

        var directOrder =
                post(
                        buyer,
                        "/api/demo/orders",
                        Map.of(
                                "requestId",
                                UUID.randomUUID().toString(),
                                "productId",
                                productId,
                                "version",
                                JSON.readTree(get(buyer, "/api/demo/products/" + productId).body())
                                        .get("version")
                                        .asLong(),
                                "unitPrice",
                                32.50,
                                "quantity",
                                1,
                                "option",
                                Map.of("payment", "ONLINE", "delivery", "MEETUP")));
        assertEquals(200, directOrder.statusCode());
        var orderJson = JSON.readTree(directOrder.body());
        assertEquals("AWAITING_PAYMENT", orderJson.get("order").get("status").asText());
        assertEquals("周同学", orderJson.get("order").get("buyerLabel").asText());
        assertEquals("林同学", orderJson.get("order").get("sellerLabel").asText());
        assertTrue(orderJson.get("acceptanceDeadline").isNull());
        assertFalse(orderJson.get("paymentDeadline").isNull());
        assertEquals(
                "林同学",
                JSON.readTree(get(buyer, "/api/demo/products/" + productId).body())
                        .get("sellerLabel")
                        .asText());
    }

    @Test
    void executesNegotiationCancellationSimulatedPaymentRetryAndSettlementOverHttp()
            throws Exception {
        var buyer = client();
        var seller = client();
        post(seller, "/api/demo/viewer", Map.of("persona", "SELLER"));

        JsonNode products = JSON.readTree(get(buyer, "/api/demo/products").body());
        JsonNode headset = findByTitle(products, "无线头戴式耳机");
        JsonNode textbook = findByTitle(products, "高等数学教材（上册）");
        assertNotNull(headset);
        assertNotNull(textbook);

        // Negotiated flow: reserve -> accept -> propose -> confirm both -> pay fail -> pay ok ->
        // handover -> receive -> settle.
        var reserved =
                post(
                        buyer,
                        "/api/demo/orders",
                        Map.of(
                                "requestId",
                                UUID.randomUUID().toString(),
                                "productId",
                                headset.get("id").asText(),
                                "version",
                                headset.get("version").asLong(),
                                "unitPrice",
                                45.00,
                                "quantity",
                                1));
        assertEquals(200, reserved.statusCode());
        String orderId = JSON.readTree(reserved.body()).get("order").get("id").asText();
        assertEquals("AWAITING_SELLER", JSON.readTree(reserved.body()).get("order").get("status")
                .asText());

        var accepted =
                post(
                        seller,
                        "/api/demo/orders/" + orderId + "/step",
                        Map.of("step", "ACCEPT", "version", 0));
        assertEquals(200, accepted.statusCode());
        assertEquals("NEGOTIATING", JSON.readTree(accepted.body()).get("order").get("status")
                .asText());

        var proposed =
                post(
                        buyer,
                        "/api/demo/orders/" + orderId + "/proposal",
                        Map.of("payment", "ONLINE", "delivery", "MEETUP"));
        assertEquals(200, proposed.statusCode());
        long proposalVersion =
                JSON.readTree(proposed.body()).get("progress").get("proposal").get("version")
                        .asLong();

        post(
                buyer,
                "/api/demo/orders/" + orderId + "/step",
                Map.of("step", "CONFIRM", "version", proposalVersion));
        var agreed =
                post(
                        seller,
                        "/api/demo/orders/" + orderId + "/step",
                        Map.of("step", "CONFIRM", "version", proposalVersion));
        assertEquals("AWAITING_PAYMENT", JSON.readTree(agreed.body()).get("order").get("status")
                .asText());

        var failedPay =
                post(buyer, "/api/demo/orders/" + orderId + "/payment", Map.of("succeeded", false));
        assertEquals(200, failedPay.statusCode());
        assertEquals("FAILED", JSON.readTree(failedPay.body()).get("payment").get("capture")
                .asText());
        assertEquals("AWAITING_PAYMENT", JSON.readTree(failedPay.body()).get("order").get("status")
                .asText());

        var paid =
                post(buyer, "/api/demo/orders/" + orderId + "/payment", Map.of("succeeded", true));
        assertEquals(200, paid.statusCode());
        assertEquals("AWAITING_DELIVERY", JSON.readTree(paid.body()).get("order").get("status")
                .asText());

        post(
                seller,
                "/api/demo/orders/" + orderId + "/step",
                Map.of("step", "HAND_OVER", "version", 0));
        var completed =
                post(
                        buyer,
                        "/api/demo/orders/" + orderId + "/step",
                        Map.of("step", "RECEIVE", "version", 0));
        assertEquals("COMPLETED", JSON.readTree(completed.body()).get("order").get("status")
                .asText());

        app.getBean(PaymentWorkJob.class).processDueWork();
        var settled = JSON.readTree(get(buyer, "/api/demo/orders/" + orderId).body());
        assertEquals("SUCCEEDED", settled.get("payment").get("settlement").asText());
        assertTrue(settled.get("events").size() >= 6);

        // Mutual cancellation flow: request -> decline -> request again -> agree.
        var bookOrder =
                post(
                        buyer,
                        "/api/demo/orders",
                        Map.of(
                                "requestId",
                                UUID.randomUUID().toString(),
                                "productId",
                                textbook.get("id").asText(),
                                "version",
                                textbook.get("version").asLong(),
                                "unitPrice",
                                10.00,
                                "quantity",
                                2,
                                "option",
                                Map.of("payment", "IN_PERSON", "delivery", "MEETUP")));
        String bookOrderId = JSON.readTree(bookOrder.body()).get("order").get("id").asText();

        var firstCancel =
                post(
                        buyer,
                        "/api/demo/orders/" + bookOrderId + "/cancellation",
                        Map.of("reason", "临时不需要"));
        long firstReqId = JSON.readTree(firstCancel.body()).get("cancellation").get("id").asLong();
        var declined =
                post(
                        seller,
                        "/api/demo/orders/" + bookOrderId + "/cancellation/answer",
                        Map.of("requestId", firstReqId, "agree", false));
        assertEquals(
                "REJECTED", JSON.readTree(declined.body()).get("cancellation").get("decision")
                        .asText());

        var secondCancel =
                post(
                        buyer,
                        "/api/demo/orders/" + bookOrderId + "/cancellation",
                        Map.of("reason", "已和室友借到"));
        long secondReqId =
                JSON.readTree(secondCancel.body()).get("cancellation").get("id").asLong();
        var cancelled =
                post(
                        seller,
                        "/api/demo/orders/" + bookOrderId + "/cancellation/answer",
                        Map.of("requestId", secondReqId, "agree", true));
        assertEquals("CANCELLED", JSON.readTree(cancelled.body()).get("order").get("status")
                .asText());

        var bookAfterCancel =
                JSON.readTree(get(buyer, "/api/demo/products/" + textbook.get("id").asText())
                        .body());
        assertEquals(6, bookAfterCancel.get("details").get("availableQuantity").asInt());
    }

    private static JsonNode findByTitle(JsonNode products, String title) {
        for (JsonNode product : products) {
            if (title.equals(product.get("title").asText())) {
                return product;
            }
        }
        return null;
    }

    private ConfigurableApplicationContext startDemoApp(String databaseUrl) {
        return new SpringApplicationBuilder(CampusMarketApplication.class)
                .profiles("demo")
                .run(
                        "--server.port=0",
                        "--spring.datasource.url=" + databaseUrl,
                        "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
                        "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}");
    }

    private static void resetDemoData(JdbcTemplate sql) {
        sql.update("DELETE FROM simulated_return_fund_effect");
        sql.update("DELETE FROM after_sale_activity");
        sql.update("DELETE FROM after_sale_request");
        sql.update("DELETE FROM delivery_task");
        sql.update("DELETE FROM delivery_issue");
        sql.update("DELETE FROM simulated_fund_effect");
        sql.update("DELETE FROM order_payment");
        sql.update("DELETE FROM order_cancellation");
        sql.update("DELETE FROM market_report");
        sql.update("DELETE FROM market_order");
        sql.update("DELETE FROM market_product_review");
        sql.update("DELETE FROM market_product");
        sql.update("DELETE FROM operation_log");
        sql.update("DELETE FROM account_restriction");
        sql.update("DELETE FROM market_user_role");
        sql.update("DELETE FROM market_user");
    }

    private static HttpClient client() {
        return HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(HttpClient client, String path, Object body)
            throws Exception {
        return postRaw(client, path, JSON.writeValueAsString(body));
    }

    private HttpResponse<String> postRaw(HttpClient client, String path, String jsonBody)
            throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create(baseUrl + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                        .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
