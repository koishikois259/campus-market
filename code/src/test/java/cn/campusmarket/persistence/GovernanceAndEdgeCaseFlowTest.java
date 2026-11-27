package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.administration.application.ModerationService;
import cn.campusmarket.administration.application.TradeStatisticsService;
import cn.campusmarket.administration.domain.Report;
import cn.campusmarket.aftersale.application.AfterSaleRefundWork;
import cn.campusmarket.aftersale.application.AfterSaleService;
import cn.campusmarket.aftersale.domain.AfterSaleRequest;
import cn.campusmarket.audit.application.AuditQuery;
import cn.campusmarket.audit.application.AuditQueryService;
import cn.campusmarket.delivery.application.DeliveryService;
import cn.campusmarket.delivery.domain.DeliveryTask;
import cn.campusmarket.order.application.OrderService;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.order.infrastructure.OrderDeadlineJob;
import cn.campusmarket.payment.application.PaymentService;
import cn.campusmarket.payment.application.PaymentStore;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.payment.infrastructure.PaymentWorkJob;
import cn.campusmarket.product.application.ProductCatalog;
import cn.campusmarket.product.application.ProductService;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.reservation.application.ReservationService;
import cn.campusmarket.user.application.AccountRoleService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(
        named = "CAMPUS_MARKET_TEST_DB_URL",
        matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_test")
class GovernanceAndEdgeCaseFlowTest {
    private final MutableClock clock = new MutableClock();
    private final List<Long> users = new ArrayList<>();
    private final List<UUID> products = new ArrayList<>();
    private ConfigurableApplicationContext app;
    private JdbcTemplate sql;
    private long buyer;
    private long seller;
    private long outsider;
    private long admin;
    private long courier;

    @BeforeEach
    void start() {
        app =
                new SpringApplicationBuilder(CampusMarketApplication.class)
                        .web(WebApplicationType.NONE)
                        .initializers(
                                (GenericApplicationContext context) ->
                                        context.registerBean(
                                                Clock.class,
                                                () -> clock,
                                                bean -> bean.setPrimary(true)))
                        .run(
                                "--spring.datasource.url="
                                        + System.getenv("CAMPUS_MARKET_TEST_DB_URL"),
                                "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
                                "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}");
        sql = app.getBean(JdbcTemplate.class);
        buyer = account();
        seller = account();
        outsider = account();
        admin = account();
        courier = account();
        sql.update("INSERT INTO market_user_role VALUES (?, 'ADMIN')", admin);
        sql.update("INSERT INTO market_user_role VALUES (?, 'DELIVERY_AGENT')", courier);
    }

    @AfterEach
    void cleanUp() {
        if (app != null && app.isActive()) {
            try {
                for (UUID product : products) {
                    String id = product.toString();
                    sql.update(
                            """
                            DELETE f FROM simulated_return_fund_effect f
                            JOIN market_order o ON o.id = f.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE a FROM after_sale_activity a
                            JOIN after_sale_request r ON r.id = a.request_id
                            JOIN market_order o ON o.id = r.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE r FROM after_sale_request r
                            JOIN market_order o ON o.id = r.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE t FROM delivery_task t
                            JOIN market_order o ON o.id = t.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE d FROM delivery_issue d
                            JOIN market_order o ON o.id = d.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE f FROM simulated_fund_effect f
                            JOIN market_order o ON o.id = f.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE p FROM order_payment p
                            JOIN market_order o ON o.id = p.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE c FROM order_cancellation c
                            JOIN market_order o ON o.id = c.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE r FROM market_report r
                            JOIN market_order o ON o.id = r.order_id WHERE o.product_id = ?
                            """,
                            id);
                    sql.update("DELETE FROM market_report WHERE product_id = ?", id);
                    sql.update("DELETE FROM market_order WHERE product_id = ?", id);
                    sql.update("DELETE FROM market_product_review WHERE product_id = ?", id);
                    sql.update("DELETE FROM market_product WHERE id = ?", id);
                }
                for (long user : users) {
                    sql.update("DELETE FROM operation_log WHERE actor_id = ?", user);
                    sql.update("DELETE FROM account_restriction WHERE user_id = ?", user);
                    sql.update("DELETE FROM market_user WHERE id = ?", user);
                }
            } finally {
                app.close();
            }
        }
    }

    @Test
    void restrictedSellerCannotSubmitOrBeApprovedForPublication() {
        var productService = app.getBean(ProductService.class);
        var moderation = app.getBean(ModerationService.class);

        var pending = productService.submitNewListing(seller, saleDetails("Lamp", 2, true));
        products.add(pending.id());

        moderation.restrict(admin, seller, clock.instant().plus(Duration.ofHours(12)), "Violation");

        assertThrows(
                SecurityException.class,
                () -> productService.submitNewListing(seller, saleDetails("Blocked", 1, true)));
        assertThrows(
                SecurityException.class,
                () ->
                        productService.review(
                                admin, pending.id(), pending.version(), ReviewDecision.approval()));

        var rejected =
                productService.review(
                        admin,
                        pending.id(),
                        pending.version(),
                        ReviewDecision.rejection("Restricted seller"));
        assertEquals(Product.Status.DRAFT, rejected.status());
        var catalog = app.getBean(ProductCatalog.class);
        assertEquals(1, catalog.reviewHistory(seller, pending.id()).size());
        assertEquals(1, catalog.reviewHistory(admin, pending.id()).size());
        assertThrows(SecurityException.class, () -> catalog.reviewHistory(buyer, pending.id()));
    }

    @Test
    void moderationEnforcesVisibilityAuthorizationAndOrderProductRestriction() {
        var productService = app.getBean(ProductService.class);
        var moderation = app.getBean(ModerationService.class);

        var draft = productService.createDraft(seller, saleDetails("Draft Book", 2, true));
        products.add(draft.id());
        assertThrows(
                NoSuchElementException.class,
                () ->
                        moderation.submit(
                                buyer,
                                new Report.Submission(
                                        new Report.Target(Report.TargetType.PRODUCT, draft.id()),
                                        Report.Category.OTHER,
                                        "Invisible draft",
                                        List.of())));
        assertThrows(
                SecurityException.class,
                () ->
                        moderation.submit(
                                999_999_999L,
                                new Report.Submission(
                                        new Report.Target(Report.TargetType.PRODUCT, draft.id()),
                                        Report.Category.OTHER,
                                        "Unverified",
                                        List.of())));

        var published = approve(seller, draft);
        var order = reserveOnlineMeetup(published, 1);

        assertThrows(
                SecurityException.class,
                () ->
                        moderation.submit(
                                outsider,
                                new Report.Submission(
                                        new Report.Target(
                                                Report.TargetType.ORDER, order.identity().id()),
                                        Report.Category.TRADE_CONDUCT,
                                        "Not my order",
                                        List.of())));

        var orderReport =
                moderation.submit(
                        buyer,
                        new Report.Submission(
                                new Report.Target(Report.TargetType.ORDER, order.identity().id()),
                                Report.Category.TRADE_CONDUCT,
                                "Seller refused agreed terms",
                                List.of()));
        assertTrue(
                moderation.myReports(buyer, 20, 0).stream()
                        .anyMatch(entry -> entry.id().equals(orderReport.id())));
        assertTrue(
                moderation.pendingReports(admin, 20, 0).stream()
                        .anyMatch(entry -> entry.id().equals(orderReport.id())));
        assertThrows(SecurityException.class, () -> moderation.pendingReports(buyer, 20, 0));
        assertThrows(
                SecurityException.class, () -> moderation.reviewedAndPendingReports(buyer, 20, 0));
        assertThrows(SecurityException.class, () -> moderation.myReports(999_999_999L, 20, 0));
        assertThrows(
                IllegalStateException.class, () -> moderation.release(admin, seller, "None"));

        moderation.review(
                admin,
                orderReport.id(),
                Report.Decision.RESTRICT_PRODUCT,
                "Restrict product from order report");
        assertThrows(
                IllegalStateException.class,
                () ->
                        moderation.review(
                                admin, orderReport.id(), Report.Decision.DISMISS, "Duplicate"));
        assertFalse(
                moderation.pendingReports(admin, 20, 0).stream()
                        .anyMatch(entry -> entry.id().equals(orderReport.id())));
        assertTrue(
                moderation.reviewedAndPendingReports(admin, 20, 0).stream()
                        .anyMatch(entry -> entry.id().equals(orderReport.id())));

        var reservations = app.getBean(ReservationService.class);
        var option =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.ONLINE), TradeTerms.Delivery.MEETUP);
        assertThrows(
                IllegalStateException.class,
                () ->
                        reservations.reserve(
                                outsider,
                                new ReservationService.Request(
                                        UUID.randomUUID(),
                                        published.id(),
                                        published.version(),
                                        new BigDecimal("25.00"),
                                        1,
                                        option)));
    }

    @Test
    void afterSaleSupportsCloseRejectedReopenInspectionEvidenceAndRejectsInvalidClaims() {
        var afterSale = app.getBean(AfterSaleService.class);
        var orders = app.getBean(OrderService.class);
        var payments = app.getBean(PaymentService.class);

        var unsupported = publish(saleDetails("No Return", 1, false));
        var unsupportedOrder = completeOnlineMeetupOrder(unsupported, 1, payments, orders);
        assertThrows(
                IllegalStateException.class,
                () ->
                        afterSale.submit(
                                buyer,
                                unsupportedOrder.identity().id(),
                                UUID.randomUUID(),
                                1,
                                "Want refund"));

        var gift = publish(giftDetails("Gift Plant", 1));
        var giftOrder = reserveGiftMeetup(gift, 1);
        orders.accept(seller, giftOrder.identity().id());
        orders.recordMeetupHandover(seller, giftOrder.identity().id());
        orders.confirmReceipt(buyer, giftOrder.identity().id());
        assertThrows(
                IllegalStateException.class,
                () ->
                        afterSale.submit(
                                buyer, giftOrder.identity().id(), UUID.randomUUID(), 1, "Gift"));

        var supported = publish(saleDetails("Desk Lamp", 2, true));
        var order = completeOnlineMeetupOrder(supported, 2, payments, orders);
        UUID orderId = order.identity().id();
        UUID submissionId = UUID.randomUUID();

        var first = afterSale.submit(buyer, orderId, submissionId, 2, "Flickering light");
        assertEquals(
                first.claim().id(),
                afterSale.submit(buyer, orderId, submissionId, 2, "Flickering light")
                        .claim()
                        .id());
        assertThrows(
                IllegalArgumentException.class,
                () -> afterSale.submit(buyer, orderId, submissionId, 1, "Changed quantity"));

        afterSale.addEvidence(buyer, orderId, first.claim().id(), "Uploaded video");
        assertThrows(
                SecurityException.class,
                () -> afterSale.addEvidence(outsider, orderId, first.claim().id(), "Intruder"));

        afterSale.reply(seller, orderId, first.claim().id(), false, "Works fine");
        var closed = afterSale.closeRejected(buyer, orderId, first.claim().id());
        assertEquals(AfterSaleRequest.Status.DENIED, closed.status());
        assertThrows(
                IllegalStateException.class,
                () -> afterSale.addEvidence(buyer, orderId, first.claim().id(), "Too late"));

        var second = afterSale.submit(buyer, orderId, UUID.randomUUID(), 2, "Re-submitted");
        afterSale.reply(seller, orderId, second.claim().id(), true, "Return accepted");
        afterSale.recordReturn(buyer, orderId, second.claim().id(), "Handed back at dorm");
        afterSale.inspect(seller, orderId, second.claim().id(), false, "Missing cable");
        var reopened =
                afterSale.resolveInspectionException(
                        admin, orderId, second.claim().id(), true, "Cable confirmed in photo");
        assertEquals(AfterSaleRequest.Status.AWAITING_INSPECTION, reopened.status());

        afterSale.inspect(seller, orderId, second.claim().id(), true, "Cable found");
        var refundWork = app.getBean(AfterSaleRefundWork.class);
        var processed = refundWork.processPending(20);
        assertTrue(
                processed.stream()
                        .anyMatch(
                                item ->
                                        item.claim().id().equals(second.claim().id())
                                                && item.status()
                                                        == AfterSaleRequest.Status.REFUNDED));

        assertThrows(IllegalArgumentException.class, () -> refundWork.processPending(0));
        assertThrows(IllegalArgumentException.class, () -> refundWork.processPending(101));
        assertThrows(SecurityException.class, () -> afterSale.overdueSellerReplies(buyer, 10, 0));
        assertThrows(SecurityException.class, () -> afterSale.failedRefunds(buyer, 10, 0));
    }

    @Test
    void deliveryBlocksUnpaidAssignmentEarlyHandoverPickedUpSellerFaultAndRevokedCourier() {
        var delivery = app.getBean(DeliveryService.class);
        var orders = app.getBean(OrderService.class);

        var product = publish(platformOnlineSaleDetails("Monitor Stand", 1));
        var option =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.ONLINE), TradeTerms.Delivery.PLATFORM);
        var order =
                app.getBean(ReservationService.class)
                        .reserve(
                                buyer,
                                new ReservationService.Request(
                                        UUID.randomUUID(),
                                        product.id(),
                                        product.version(),
                                        new BigDecimal("25.00"),
                                        1,
                                        option));
        UUID orderId = order.identity().id();
        orders.accept(seller, orderId);

        assertThrows(
                IllegalStateException.class, () -> delivery.assign(admin, orderId, courier));
        assertThrows(
                IllegalArgumentException.class, () -> delivery.assign(admin, orderId, outsider));

        var payments = app.getBean(PaymentService.class);
        var intent = payments.beginOnline(buyer, orderId).orElseThrow();
        payments.applySimulatedResult(orderId, intent.amount(), true);

        var task = delivery.assign(admin, orderId, courier);
        assertEquals(DeliveryTask.Status.ASSIGNED, task.status());
        assertThrows(IllegalStateException.class, () -> delivery.handOver(courier, orderId));

        delivery.pickUp(courier, orderId);
        assertThrows(
                IllegalStateException.class,
                () -> delivery.reportCannotDeliver(seller, orderId, "Out of stock after pickup"));

        var roles = app.getBean(AccountRoleService.class);
        roles.setDeliveryRole(admin, courier, false);
        assertThrows(SecurityException.class, () -> delivery.handOver(courier, orderId));
        assertThrows(SecurityException.class, () -> delivery.findTask(courier, orderId));
        assertThrows(SecurityException.class, () -> delivery.assignedTo(courier, 10, 0));
    }

    @Test
    void statisticsAuditAuthCancellationConflictAndScheduledJobsWorkEndToEnd() {
        var stats = app.getBean(TradeStatisticsService.class);

        assertThrows(SecurityException.class, () -> stats.forPlatform(buyer, null, null, null));
        assertThrows(SecurityException.class, () -> stats.forSeller(999_999_999L, null, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> stats.forSeller(seller, clock.instant(), clock.instant()));

        var audit = app.getBean(AuditQueryService.class);
        assertThrows(
                SecurityException.class,
                () ->
                        audit.search(
                                999_999_999L, new AuditQuery(null, null, null, null, null, 10, 0)));

        var emptyWindow =
                stats.forSeller(
                        seller,
                        Instant.parse("2020-01-01T00:00:00Z"),
                        Instant.parse("2020-01-02T00:00:00Z"));
        assertEquals(0, emptyWindow.soldQuantity());
        assertEquals(0, emptyWindow.saleAmount().compareTo(BigDecimal.ZERO));

        var product = publish(saleDetails("Textbook", 3, true));
        var orders = app.getBean(OrderService.class);
        var conflicting = reserveOnlineMeetup(product, 1);
        orders.requestCancellation(buyer, conflicting.identity().id(), "Changed mind");
        long cancelId = orders.cancellation(seller, conflicting.identity().id()).orElseThrow().id();
        orders.answerCancellation(seller, conflicting.identity().id(), cancelId, false);
        assertEquals(
                MarketOrder.Status.AWAITING_SELLER,
                orders.answerCancellation(seller, conflicting.identity().id(), cancelId, false)
                        .status());
        assertThrows(
                IllegalStateException.class,
                () ->
                        orders.answerCancellation(
                                seller, conflicting.identity().id(), cancelId, true));
        assertEquals(
                MarketOrder.Status.AWAITING_SELLER,
                orders.find(buyer, conflicting.identity().id()).status());

        var dueOrder = reserveOnlineMeetup(product, 1);
        clock.advance(Duration.ofHours(25));
        app.getBean(OrderDeadlineJob.class).expireDueOrders();
        assertEquals(
                MarketOrder.Status.CANCELLED,
                orders.find(buyer, dueOrder.identity().id()).status());

        var paidOrder =
                completeOnlineMeetupOrder(product, 1, app.getBean(PaymentService.class), orders);
        app.getBean(PaymentWorkJob.class).processDueWork();
        assertEquals(
                PaymentRecord.Work.SUCCEEDED,
                app.getBean(PaymentStore.class).find(paidOrder.identity().id()).orElseThrow()
                        .settlement());
    }

    private MarketOrder completeOnlineMeetupOrder(
            Product product, int quantity, PaymentService payments, OrderService orders) {
        var order = reserveOnlineMeetup(product, quantity);
        UUID orderId = order.identity().id();
        orders.accept(seller, orderId);
        var intent = payments.beginOnline(buyer, orderId).orElseThrow();
        payments.applySimulatedResult(orderId, intent.amount(), true);
        orders.recordMeetupHandover(seller, orderId);
        return orders.confirmReceipt(buyer, orderId);
    }

    private MarketOrder reserveOnlineMeetup(Product product, int quantity) {
        var option =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.ONLINE), TradeTerms.Delivery.MEETUP);
        return app.getBean(ReservationService.class)
                .reserve(
                        buyer,
                        new ReservationService.Request(
                                UUID.randomUUID(),
                                product.id(),
                                product.version(),
                                new BigDecimal("25.00"),
                                quantity,
                                option));
    }

    private MarketOrder reserveGiftMeetup(Product product, int quantity) {
        var option = new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.MEETUP);
        return app.getBean(ReservationService.class)
                .reserve(
                        buyer,
                        new ReservationService.Request(
                                UUID.randomUUID(),
                                product.id(),
                                product.version(),
                                BigDecimal.ZERO,
                                quantity,
                                option));
    }

    private Product publish(ProductDetails details) {
        var service = app.getBean(ProductService.class);
        var draft = service.createDraft(seller, details);
        products.add(draft.id());
        return approve(seller, draft);
    }

    private Product approve(long owner, Product draft) {
        var service = app.getBean(ProductService.class);
        var pending = service.submitForReview(owner, draft.id(), draft.version());
        return service.review(admin, pending.id(), pending.version(), ReviewDecision.approval());
    }

    private static ProductDetails saleDetails(String title, int quantity, boolean afterSale) {
        return new ProductDetails(
                title,
                "Clean sample item",
                "生活用品",
                ProductDetails.Condition.NEW_UNUSED,
                null,
                List.of(),
                quantity,
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        new BigDecimal("25.00"),
                        afterSale
                                ? TradeTerms.AfterSale.SUPPORTED
                                : TradeTerms.AfterSale.UNSUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE),
                        Set.of(TradeTerms.Delivery.MEETUP)));
    }

    private static ProductDetails platformOnlineSaleDetails(String title, int quantity) {
        return new ProductDetails(
                title,
                "Platform delivery item",
                "数码电子",
                ProductDetails.Condition.NEW_UNUSED,
                null,
                List.of(),
                quantity,
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        new BigDecimal("25.00"),
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE),
                        Set.of(TradeTerms.Delivery.PLATFORM)));
    }

    private static ProductDetails giftDetails(String title, int quantity) {
        return new ProductDetails(
                title,
                "Free campus gift",
                "生活用品",
                ProductDetails.Condition.NEW_UNUSED,
                null,
                List.of(),
                quantity,
                new TradeTerms(
                        TradeTerms.Type.GIFT,
                        BigDecimal.ZERO,
                        null,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(),
                        Set.of(TradeTerms.Delivery.MEETUP)));
    }

    private long account() {
        String email = UUID.randomUUID() + "@campus.example";
        sql.update(
                "INSERT INTO market_user (email, email_verified_at) VALUES (?, CURRENT_TIMESTAMP)",
                email);
        long id = sql.queryForObject("SELECT id FROM market_user WHERE email = ?", Long.class,
                email);
        users.add(id);
        return id;
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current =
                new AtomicReference<>(Instant.parse("2026-06-01T10:00:00Z"));

        void advance(Duration delta) {
            current.updateAndGet(now -> now.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
