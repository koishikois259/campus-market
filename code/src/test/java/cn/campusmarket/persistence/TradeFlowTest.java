package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.administration.application.ModerationService;
import cn.campusmarket.administration.application.TradeStatisticsService;
import cn.campusmarket.administration.domain.Report;
import cn.campusmarket.aftersale.application.AfterSaleRefundWork;
import cn.campusmarket.aftersale.application.AfterSaleService;
import cn.campusmarket.aftersale.application.AfterSaleStore;
import cn.campusmarket.aftersale.domain.AfterSaleRequest.Status;
import cn.campusmarket.aftersale.infrastructure.AfterSaleReminderJob;
import cn.campusmarket.audit.application.AuditQuery;
import cn.campusmarket.audit.application.AuditQueryService;
import cn.campusmarket.audit.domain.OperationLog;
import cn.campusmarket.delivery.application.DeliveryService;
import cn.campusmarket.delivery.domain.DeliveryIssue;
import cn.campusmarket.delivery.domain.DeliveryTask;
import cn.campusmarket.order.application.OrderService;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.payment.application.PaymentChannel;
import cn.campusmarket.payment.application.PaymentService;
import cn.campusmarket.payment.application.ReturnFundsChannel;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.payment.infrastructure.SimulatedPaymentChannel;
import cn.campusmarket.payment.infrastructure.SimulatedReturnFundsChannel;
import cn.campusmarket.product.application.ProductCatalog;
import cn.campusmarket.product.application.ProductService;
import cn.campusmarket.product.application.ProductStore;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ProductImage;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.reservation.application.ReservationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(
        named = "CAMPUS_MARKET_TEST_DB_URL",
        matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_test")
class TradeFlowTest {
    private final TestClock clock = new TestClock();
    private final List<Long> users = new ArrayList<>();
    private final List<UUID> products = new ArrayList<>();
    private ConfigurableApplicationContext app;
    private JdbcTemplate sql;
    private long buyer;
    private long seller;
    private long admin;
    private long courier;
    private long anotherCourier;
    private final AtomicReference<PaymentChannel.Operation> failNext = new AtomicReference<>();
    private final AtomicReference<ReturnFundsChannel.Operation> failNextReturn =
            new AtomicReference<>();

    @BeforeEach
    void start() {
        connect();
        buyer = account();
        seller = account();
        admin = account();
        courier = account();
        anotherCourier = account();
        sql.update("INSERT INTO market_user_role VALUES (?, 'ADMIN')", admin);
        sql.update("INSERT INTO market_user_role VALUES (?, 'DELIVERY_AGENT')", courier);
        sql.update("INSERT INTO market_user_role VALUES (?, 'DELIVERY_AGENT')", anotherCourier);
    }

    private void connect() {
        app =
                new SpringApplicationBuilder(CampusMarketApplication.class)
                        .web(WebApplicationType.NONE)
                        .initializers(
                                (GenericApplicationContext context) -> {
                                    context.registerBean(
                                            Clock.class,
                                            () -> clock,
                                            bean -> bean.setPrimary(true));
                                    context.registerBean(
                                            "controlledChannel",
                                            PaymentChannel.class,
                                            () -> {
                                                var simulation =
                                                        context.getBean(
                                                                SimulatedPaymentChannel.class);
                                                return (order, operation, amount) ->
                                                        failNext.compareAndSet(operation, null)
                                                                ? PaymentChannel.Result.FAILED
                                                                : simulation.execute(
                                                                        order, operation, amount);
                                            },
                                            bean -> bean.setPrimary(true));
                                    context.registerBean(
                                            "controlledReturnChannel",
                                            ReturnFundsChannel.class,
                                            () ->
                                                    new TestReturnFunds(
                                                            context.getBean(
                                                                    SimulatedReturnFundsChannel
                                                                            .class)),
                                            bean -> bean.setPrimary(true));
                                })
                        .run(
                                "--spring.datasource.url="
                                        + System.getenv("CAMPUS_MARKET_TEST_DB_URL"),
                                "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
                                "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}");
        sql = app.getBean(JdbcTemplate.class);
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
                            JOIN market_order o ON o.id = r.order_id
                            WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE t FROM delivery_task t JOIN market_order o ON o.id = t.order_id
                            WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE d FROM delivery_issue d JOIN market_order o ON o.id = d.order_id
                            WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE f FROM simulated_fund_effect f
                            JOIN market_order o ON o.id = f.order_id
                            WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE p FROM order_payment p JOIN market_order o ON o.id = p.order_id
                            WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE c FROM order_cancellation c
                            JOIN market_order o ON o.id = c.order_id
                            WHERE o.product_id = ?
                            """,
                            id);
                    sql.update(
                            """
                            DELETE r FROM market_report r
                            LEFT JOIN market_order o ON o.id = r.order_id
                            WHERE r.product_id = ? OR o.product_id = ?
                            """,
                            id,
                            id);
                    sql.update("DELETE FROM market_order WHERE product_id = ?", id);
                    sql.update("DELETE FROM market_product_review WHERE product_id = ?", id);
                    sql.update("DELETE FROM market_product WHERE id = ?", id);
                }
                for (long id : users) {
                    sql.update("DELETE FROM account_restriction WHERE user_id = ?", id);
                    sql.update("DELETE FROM market_user WHERE id = ?", id);
                }
            } finally {
                app.close();
            }
        }
    }

    @Test
    void returnWindowUsesReceiptTimeAndTheOriginalAfterSaleDeclaration() {
        Product item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        UUID order = completedOffline(item, 3);
        assertThrows(
                SecurityException.class,
                () -> afterSale().submit(seller, order, UUID.randomUUID(), 1, "Wrong buyer"));
        final var initial = afterSale().submit(buyer, order, UUID.randomUUID(), 1, "Within window");
        clock.advance(Duration.ofHours(168));
        var deadline = afterSale().submit(buyer, order, UUID.randomUUID(), 1, "At deadline");
        assertEquals(new BigDecimal("10.00"), deadline.claim().amount());
        clock.advance(Duration.ofSeconds(1));
        assertThrows(
                IllegalStateException.class,
                () -> afterSale().submit(buyer, order, UUID.randomUUID(), 1, "Too late"));
        assertEquals(
                initial,
                afterSale()
                        .submit(buyer, order, initial.claim().submissionId(), 1, "Within window"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        afterSale()
                                .submit(
                                        buyer,
                                        order,
                                        initial.claim().submissionId(),
                                        2,
                                        "Within window"));
        assertThrows(SecurityException.class, () -> afterSale().forOrder(courier, order));

        Product unsupported =
                publish(
                        1,
                        false,
                        TradeTerms.Confirmation.SKIPPED,
                        TradeTerms.AfterSale.UNSUPPORTED);
        UUID unsupportedOrder = completedOffline(unsupported, 1);
        assertThrows(
                IllegalStateException.class,
                () ->
                        afterSale()
                                .submit(
                                        buyer,
                                        unsupportedOrder,
                                        UUID.randomUUID(),
                                        1,
                                        "No policy"));
        Product gift = publish(1, true, TradeTerms.Confirmation.SKIPPED);
        UUID giftOrder =
                reserveAndAccept(
                        gift, new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.MEETUP));
        orders().confirmReceipt(buyer, giftOrder);
        assertThrows(
                IllegalStateException.class,
                () -> afterSale().submit(buyer, giftOrder, UUID.randomUUID(), 1, "Gift"));
    }

    @Test
    void simultaneousReturnClaimsCannotReserveMoreThanPurchased() throws Exception {
        var item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        UUID order = completedOffline(item, 3);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = pool.submit(() -> tryClaim(start, order));
            Future<Boolean> second = pool.submit(() -> tryClaim(start, order));
            start.countDown();
            assertTrue(first.get(10, TimeUnit.SECONDS) ^ second.get(10, TimeUnit.SECONDS));
            var winner = afterSale().forOrder(buyer, order).get(0);
            assertEquals(2, winner.claim().quantity());
            afterSale().reply(seller, order, winner.claim().id(), false, "Seller rejects");
            afterSale().escalate(buyer, order, winner.claim().id(), "Please review");
            afterSale().decide(admin, order, winner.claim().id(), false, "Claim denied");
            assertEquals(
                    3,
                    afterSale()
                            .submit(buyer, order, UUID.randomUUID(), 3, "Capacity released")
                            .claim()
                            .quantity());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void overdueReplyOnlyAllowsEscalationAndInspectionFailureNeedsAdminDecision() {
        var item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        UUID order = completedOffline(item, 1);
        final var request = afterSale().submit(buyer, order, UUID.randomUUID(), 1, "Wrong edition");
        UUID id = request.claim().id();
        clock.advance(Duration.ofHours(48).minusSeconds(1));
        assertThrows(
                IllegalStateException.class,
                () -> afterSale().escalate(buyer, order, id, "Too soon"));
        clock.advance(Duration.ofSeconds(1));
        assertTrue(
                afterSale().overdueSellerReplies(admin, 100, 0).stream()
                        .anyMatch(overdue -> overdue.claim().id().equals(id)));
        assertEquals(Status.AWAITING_SELLER, afterSale().forOrder(buyer, order).get(0).status());
        assertEquals(
                Status.ADMIN_REVIEW, afterSale().escalate(buyer, order, id, "No reply").status());
        assertThrows(
                SecurityException.class,
                () -> afterSale().decide(buyer, order, id, true, "Approve"));
        afterSale().addEvidence(seller, order, id, "Edition printed on receipt");
        afterSale().decide(admin, order, id, true, "Approve after review");
        assertThrows(
                IllegalStateException.class,
                () -> afterSale().confirmOfflineRefund(buyer, order, id));
        afterSale().recordReturn(buyer, order, id, "Handed back in person");
        assertEquals(
                Status.RETURN_EXCEPTION,
                afterSale().inspect(seller, order, id, false, "Damaged").status());
        assertThrows(
                IllegalStateException.class,
                () -> afterSale().confirmOfflineRefund(buyer, order, id));
        afterSale().resolveInspectionException(admin, order, id, false, "Damage verified");
        assertEquals(Status.DENIED, afterSale().forOrder(buyer, order).get(0).status());
        assertEquals(MarketOrder.Status.COMPLETED, orders().find(buyer, order).status());
        assertEquals(0, stock(item).details().availableQuantity());
    }

    @Test
    void offlineRefundRequiresBuyerAndReturnedUnitsRequireProductReview() {
        var item = publish(2, false, TradeTerms.Confirmation.SKIPPED);
        UUID order = completedOffline(item, 2);
        UUID id = acceptedReturn(order, 1);
        assertThrows(
                SecurityException.class, () -> afterSale().confirmOfflineRefund(seller, order, id));
        assertThrows(
                IllegalStateException.class,
                () -> afterSale().prepareRelistDraft(seller, order, id));
        for (int index = 0; index < 10; index++) {
            assertEquals(
                    Status.REFUNDED, afterSale().confirmOfflineRefund(buyer, order, id).status());
        }
        assertEquals(1, countActions(order, id, AfterSaleStore.Action.REFUNDED_OFFLINE));
        assertEquals(0, returnEffects(order, "REFUND"));
        UUID draft = afterSale().prepareRelistDraft(seller, order, id);
        products.add(draft);
        assertEquals(draft, afterSale().prepareRelistDraft(seller, order, id));
        var catalog = app.getBean(ProductCatalog.class);
        assertTrue(catalog.find(OptionalLong.empty(), draft).isEmpty());
        var initial = catalog.find(OptionalLong.of(seller), draft).orElseThrow();
        var productsService = app.getBean(ProductService.class);
        assertThrows(
                IllegalArgumentException.class,
                () -> productsService.revise(seller, draft, initial.version(), item.details()));
        var revised =
                productsService.revise(
                        seller,
                        draft,
                        initial.version(),
                        new ProductDetails(
                                "Returned book",
                                "Reviewed condition",
                                "Books",
                                ProductDetails.Condition.NEW_UNUSED,
                                null,
                                List.of(),
                                1,
                                item.details().terms()));
        var pending = productsService.submitForReview(seller, draft, revised.version());
        assertTrue(catalog.find(OptionalLong.empty(), draft).isEmpty());
        productsService.review(admin, draft, pending.version(), ReviewDecision.approval());
        assertEquals(
                1,
                catalog.find(OptionalLong.empty(), draft)
                        .orElseThrow()
                        .details()
                        .availableQuantity());
        assertEquals(0, stock(item).details().availableQuantity());
    }

    @Test
    void onlineRefundsUseHeldFundsThenWaitForSellerFundsAfterNetSettlement() {
        var item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        UUID order = completedOnline(item, 3);
        UUID first = acceptedReturn(order, 1);
        app.getBean(AfterSaleRefundWork.class).processPending(100);
        assertEquals(Status.REFUNDED, afterSale().forOrder(buyer, order).get(0).status());
        payments().processPending(order);
        assertEquals(
                new BigDecimal("20.00"),
                sql.queryForObject(
                        """
                        SELECT amount FROM simulated_fund_effect
                        WHERE order_id = ? AND operation = 'SETTLE'
                        """,
                        BigDecimal.class,
                        order.toString()));

        UUID second = acceptedReturn(order, 2);
        assertEquals(Status.REFUNDING, afterSale().processSimulatedRefund(order, second).status());
        assertEquals(1, returnEffects(order, "REFUND"));
        assertThrows(
                SecurityException.class,
                () -> afterSale().confirmSimulatedSellerFunds(buyer, order, second));
        afterSale().confirmSimulatedSellerFunds(seller, order, second);
        afterSale().confirmSimulatedSellerFunds(seller, order, second);
        failNextReturn.set(ReturnFundsChannel.Operation.REFUND);
        assertEquals(
                "ONLINE_REFUND_FAILED",
                afterSale().processSimulatedRefund(order, second).refundFailure());
        assertTrue(
                afterSale().failedRefunds(admin, 100, 0).stream()
                        .anyMatch(failed -> failed.claim().id().equals(second)));
        app.close();
        connect();
        assertThrows(
                SecurityException.class,
                () -> afterSale().retrySimulatedRefund(buyer, order, second));
        for (int index = 0; index < 10; index++) {
            assertEquals(
                    Status.REFUNDED,
                    afterSale().retrySimulatedRefund(admin, order, second).status());
        }
        assertEquals(2, returnEffects(order, "REFUND"));
        assertEquals(1, returnEffects(order, "SELLER_RETURN"));
        assertEquals(
                new BigDecimal("30.00"),
                app.getBean(SimulatedReturnFundsChannel.class).totalRefunded(order));
        assertThrows(
                IllegalArgumentException.class,
                () -> afterSale().submit(buyer, order, UUID.randomUUID(), 1, "Too many returned"));
        assertEquals(MarketOrder.Status.COMPLETED, orders().find(buyer, order).status());
    }

    private boolean tryClaim(CountDownLatch start, UUID order) throws InterruptedException {
        start.await();
        try {
            afterSale().submit(buyer, order, UUID.randomUUID(), 2, "Partial return");
            return true;
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
    }

    private UUID acceptedReturn(UUID order, int quantity) {
        UUID id =
                afterSale()
                        .submit(buyer, order, UUID.randomUUID(), quantity, "Wrong edition")
                        .claim()
                        .id();
        afterSale().reply(seller, order, id, true, "Agreed");
        afterSale().recordReturn(buyer, order, id, "Returned in person");
        afterSale().inspect(seller, order, id, true, "All units accepted");
        return id;
    }

    private UUID completedOnline(Product item, int quantity) {
        var order =
                reservations()
                        .reserve(
                                buyer, request(item, online(TradeTerms.Delivery.MEETUP), quantity));
        UUID id = order.identity().id();
        orders().accept(seller, id);
        payments().beginOnline(buyer, id).orElseThrow();
        payments().applySimulatedResult(id, order.snapshot().total(), true);
        orders().confirmReceipt(buyer, id);
        return id;
    }

    private UUID completedOffline(Product item, int quantity) {
        var meetup =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.IN_PERSON), TradeTerms.Delivery.MEETUP);
        UUID id = reservations().reserve(buyer, request(item, meetup, quantity)).identity().id();
        orders().accept(seller, id);
        payments().confirmOffline(seller, id);
        orders().confirmReceipt(buyer, id);
        return id;
    }

    private long countActions(UUID order, UUID request, AfterSaleStore.Action action) {
        return afterSale().history(buyer, order, request).stream()
                .filter(activity -> activity.action() == action)
                .count();
    }

    private int returnEffects(UUID order, String operation) {
        return sql.queryForObject(
                """
                SELECT COUNT(*) FROM simulated_return_fund_effect
                WHERE order_id = ? AND operation = ?
                """,
                Integer.class,
                order.toString(),
                operation);
    }

    private AfterSaleService afterSale() {
        return app.getBean(AfterSaleService.class);
    }

    @Test
    void courierCanOnlyOperateOwnPaidTaskAndHandoverDoesNotConfirmReceipt() {
        Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.PLATFORM));
        assertThrows(IllegalStateException.class, () -> deliveries().assign(admin, id, courier));
        payments().beginOnline(buyer, id).orElseThrow();
        payments().applySimulatedResult(id, BigDecimal.TEN, true);
        assertThrows(SecurityException.class, () -> deliveries().assign(seller, id, courier));
        assertThrows(IllegalArgumentException.class, () -> deliveries().assign(admin, id, buyer));
        var task = deliveries().assign(admin, id, courier);
        assertEquals(task, deliveries().assign(admin, id, courier));
        assertThrows(SecurityException.class, () -> deliveries().findTask(anotherCourier, id));
        assertTrue(deliveries().assignedTo(anotherCourier, 10, 0).isEmpty());
        assertThrows(IllegalStateException.class, () -> deliveries().handOver(courier, id));
        assertThrows(IllegalStateException.class, () -> orders().confirmReceipt(buyer, id));
        var picked = deliveries().pickUp(courier, id);
        clock.advance(Duration.ofMinutes(1));
        assertEquals(picked, deliveries().pickUp(courier, id));
        assertEquals(DeliveryTask.Status.HANDED_OVER, deliveries().handOver(courier, id).status());
        assertEquals(MarketOrder.Status.AWAITING_DELIVERY, orders().find(buyer, id).status());
        assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, id).status());
        assertEquals(0, stock(item).activeTradeCount());
    }

    @Test
    void concurrentAssignmentKeepsOneCourierAndRejectsTheOther() throws Exception {
        var item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
        UUID id =
                reserveAndAccept(
                        item,
                        new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.PLATFORM));
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = pool.submit(() -> tryAssign(start, id, courier));
            Future<Boolean> second = pool.submit(() -> tryAssign(start, id, anotherCourier));
            start.countDown();
            assertTrue(first.get(10, TimeUnit.SECONDS) ^ second.get(10, TimeUnit.SECONDS));
            int firstTasks = deliveries().assignedTo(courier, 10, 0).size();
            int secondTasks = deliveries().assignedTo(anotherCourier, 10, 0).size();
            assertEquals(1, firstTasks + secondTasks);
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private boolean tryAssign(CountDownLatch start, UUID id, long assignee)
            throws InterruptedException {
        start.await();
        try {
            deliveries().assign(admin, id, assignee);
            return true;
        } catch (IllegalStateException alreadyAssigned) {
            return false;
        }
    }

    @Test
    void noCourierRequiresBothSidesToAgreeAndKeepsGiftFree() {
        Product item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
        UUID id =
                reserveAndAccept(
                        item,
                        new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.PLATFORM));
        var issue = deliveries().reportNoCourier(admin, id, "No available courier");
        assertThrows(
                SecurityException.class, () -> deliveries().agreeToMeetup(courier, id, issue.id()));
        assertEquals(
                DeliveryIssue.Resolution.OPEN,
                deliveries().agreeToMeetup(buyer, id, issue.id()).resolution());
        assertThrows(IllegalStateException.class, () -> orders().confirmReceipt(buyer, id));
        assertEquals(
                DeliveryIssue.Resolution.MEETUP,
                deliveries().agreeToMeetup(seller, id, issue.id()).resolution());
        assertEquals(TradeTerms.Delivery.MEETUP, orders().find(buyer, id).deliveryMethod());
        assertEquals(
                TradeTerms.Delivery.PLATFORM,
                orders().find(buyer, id).snapshot().selection().delivery());
        assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, id).status());
        assertTrue(payments().processPending(id).isEmpty());
    }

    @Test
    void failedPickedUpDeliveryNeedsVerificationAndRefundDoesNotRelistGoods() {
        Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.PLATFORM));
        payments().beginOnline(buyer, id).orElseThrow();
        payments().applySimulatedResult(id, BigDecimal.TEN, true);
        deliveries().assign(admin, id, courier);
        deliveries().pickUp(courier, id);
        var issue = deliveries().reportTaskFailure(courier, id, "Could not reach the buyer");
        assertThrows(
                IllegalStateException.class,
                () -> deliveries().cancelAfterReview(admin, id, issue.id(), "No return evidence"));
        assertThrows(
                IllegalStateException.class,
                () -> deliveries().agreeToMeetup(buyer, id, issue.id()));
        assertThrows(
                SecurityException.class,
                () ->
                        deliveries()
                                .verifyGoods(
                                        seller,
                                        id,
                                        issue.id(),
                                        DeliveryIssue.GoodsState.RETURNED,
                                        "Returned"));
        deliveries()
                .verifyGoods(admin, id, issue.id(), DeliveryIssue.GoodsState.RETURNED, "Returned");
        deliveries().cancelAfterReview(admin, id, issue.id(), "Verified cancellation");
        assertEquals(DeliveryTask.Status.CLOSED, deliveries().findTask(courier, id).status());
        assertThrows(IllegalStateException.class, () -> deliveries().handOver(courier, id));
        assertEquals(
                PaymentRecord.Work.SUCCEEDED, payments().processPending(id).orElseThrow().refund());
        assertEquals(1, effects(id, "REFUND"));
        assertEquals(0, stock(item).details().availableQuantity());
        assertEquals(0, stock(item).activeTradeCount());
    }

    @Test
    void sellerCanReportNewFailureAfterVerifiedCourierReturnAndMeetupSwitch() {
        Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.PLATFORM));
        payments().beginOnline(buyer, id).orElseThrow();
        payments().applySimulatedResult(id, BigDecimal.TEN, true);
        deliveries().assign(admin, id, courier);
        deliveries().pickUp(courier, id);
        var failed = deliveries().reportTaskFailure(courier, id, "Courier could not deliver");
        deliveries()
                .verifyGoods(
                        admin,
                        id,
                        failed.id(),
                        DeliveryIssue.GoodsState.RETURNED,
                        "Seller received the item");
        deliveries().agreeToMeetup(buyer, id, failed.id());
        deliveries().agreeToMeetup(seller, id, failed.id());

        var newIssue =
                deliveries().reportCannotDeliver(seller, id, "Seller cannot deliver at meetup");
        assertEquals(DeliveryIssue.GoodsState.NOT_PICKED, newIssue.goods());
        assertEquals(DeliveryTask.Status.CLOSED, deliveries().findTask(courier, id).status());
        deliveries().cancelAfterReview(admin, id, newIssue.id(), "Seller failure verified");
        assertEquals(MarketOrder.Status.CANCELLED, orders().find(buyer, id).status());
        assertEquals(
                PaymentRecord.Work.SUCCEEDED, payments().processPending(id).orElseThrow().refund());
        assertEquals(0, stock(item).details().availableQuantity());
    }

    @Test
    void ordinaryCancellationBeforePickupClosesAnAssignedGiftTask() {
        Product item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
        UUID id =
                reserveAndAccept(
                        item,
                        new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.PLATFORM));
        deliveries().assign(admin, id, courier);
        for (int retry = 0; retry < 10; retry++) {
            orders().requestCancellation(buyer, id, "Cannot collect");
        }
        assertEquals(buyer, orders().cancellation(seller, id).orElseThrow().requester());
        assertEquals(DeliveryTask.Status.CLOSED, deliveries().findTask(courier, id).status());
        assertThrows(IllegalStateException.class, () -> deliveries().pickUp(courier, id));
        assertEquals(1, stock(item).details().availableQuantity());
    }

    @Test
    void handedOverMeetupGiftCannotReturnStockThroughOrdinaryCancellation() {
        var item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
        UUID id =
                reserveAndAccept(
                        item, new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.MEETUP));
        assertThrows(SecurityException.class, () -> orders().recordMeetupHandover(buyer, id));
        orders().recordMeetupHandover(seller, id);
        assertThrows(
                IllegalStateException.class,
                () -> orders().requestCancellation(buyer, id, "Already received the item"));
        assertEquals(0, stock(item).details().availableQuantity());
        assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, id).status());
    }

    @Test
    void noCourierReleasesUntouchedStockButUnavailableGoodsNeverRelistAutomatically() {
        Product item = publish(2, true, TradeTerms.Confirmation.SKIPPED);
        var option = new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.PLATFORM);
        UUID first = reserveAndAccept(item, option);
        deliveries().reportNoCourier(admin, first, "No available courier");
        orders().requestCancellation(buyer, first, "Cannot collect");
        assertEquals(
                DeliveryIssue.Resolution.CANCELLED,
                deliveries().findIssue(buyer, first).resolution());
        assertEquals(2, stock(item).details().availableQuantity());

        UUID second = reserveAndAccept(item, option);
        var issue =
                deliveries()
                        .reportCannotDeliver(seller, second, "The seller cannot supply the item");
        assertThrows(
                IllegalStateException.class,
                () -> orders().requestCancellation(buyer, second, "Cancel"));
        assertThrows(
                IllegalStateException.class,
                () -> {
                    deliveries().agreeToMeetup(buyer, second, issue.id());
                    deliveries().agreeToMeetup(seller, second, issue.id());
                });
        deliveries().cancelAfterReview(admin, second, issue.id(), "Verified unavailable");
        assertEquals(1, stock(item).details().availableQuantity());
        assertEquals(0, stock(item).activeTradeCount());
        assertTrue(payments().processPending(second).isEmpty());
    }

    @Test
    void restoresOneHundredOrdersAndTheirOriginalTermsAndDeadlinesAfterRestart() {
        var fixed = publish(50, false, TradeTerms.Confirmation.SKIPPED);
        var negotiated = publish(50, false, TradeTerms.Confirmation.REQUIRED);
        Map<UUID, MarketOrder> expected = new HashMap<>();
        for (int index = 0; index < 50; index++) {
            var order =
                    reservations()
                            .reserve(buyer, request(fixed, online(TradeTerms.Delivery.MEETUP), 1));
            if (index % 2 == 0) {
                order = orders().accept(seller, order.identity().id());
            }
            expected.put(order.identity().id(), order);
            order = reservations().reserve(buyer, request(negotiated, null, 1));
            if (index % 2 == 0) {
                UUID id = order.identity().id();
                orders().accept(seller, id);
                orders().propose(buyer, id, online(TradeTerms.Delivery.PLATFORM));
                order = orders().confirm(buyer, id, 1);
            }
            expected.put(order.identity().id(), order);
        }
        clock.advance(Duration.ofMinutes(10));
        app.close();
        connect();
        var restored = orders().history(buyer, 100, 0);
        assertEquals(100, restored.size());
        for (var order : restored) {
            var original = expected.remove(order.identity().id());
            assertNotNull(original);
            assertEquals(original.identity(), order.identity());
            assertEquals(original.snapshot(), order.snapshot());
            assertEquals(original.progress(), order.progress());
            assertEquals(original.acceptanceDeadline(), order.acceptanceDeadline());
            assertEquals(original.paymentDeadline(), order.paymentDeadline());
        }
        assertTrue(expected.isEmpty());
    }

    private DeliveryService deliveries() {
        return app.getBean(DeliveryService.class);
    }

    @Test
    void lateOnlineSuccessRefundsWithoutRestoringTheOrderAndRetriesOnlyOnce() {
        Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.MEETUP));
        assertEquals(MarketOrder.Status.AWAITING_PAYMENT, orders().find(buyer, id).status());
        payments().beginOnline(buyer, id).orElseThrow();
        orders().requestCancellation(buyer, id, "Could not collect");
        clock.advance(Duration.ofMinutes(30));
        assertEquals(
                PaymentRecord.Work.PENDING,
                payments().applySimulatedResult(id, BigDecimal.TEN, true).refund());
        assertEquals(MarketOrder.Status.CANCELLED, orders().find(buyer, id).status());
        assertEquals(1, stock(item).details().availableQuantity());
        failNext.set(PaymentChannel.Operation.REFUND);
        assertEquals(
                PaymentRecord.Work.FAILED, payments().processPending(id).orElseThrow().refund());
        assertThrows(SecurityException.class, () -> payments().retry(buyer, id));
        assertThrows(SecurityException.class, () -> payments().failedWork(buyer, 100, 0));
        assertTrue(
                payments().failedWork(admin, 100, 0).stream()
                        .anyMatch(payment -> payment.orderId().equals(id)));
        app.close();
        connect();
        for (int retry = 0; retry < 10; retry++) {
            assertEquals(
                    PaymentRecord.Work.SUCCEEDED,
                    payments().retry(admin, id).orElseThrow().refund());
            payments().applySimulatedResult(id, BigDecimal.TEN, true);
        }
        assertEquals(1, effects(id, "CAPTURE"));
        assertEquals(1, effects(id, "REFUND"));
        assertEquals(0, effects(id, "SETTLE"));
        assertEquals(1, stock(item).details().availableQuantity());
    }

    @Test
    void onlineSettlementRequiresReceiptAndFailedSettlementCanBeRetried() {
        Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.MEETUP));
        payments().beginOnline(buyer, id).orElseThrow();
        assertThrows(
                IllegalArgumentException.class,
                () -> payments().applySimulatedResult(id, BigDecimal.ONE, true));
        assertEquals(
                PaymentRecord.Capture.FAILED,
                payments().applySimulatedResult(id, BigDecimal.TEN, false).capture());
        assertEquals(MarketOrder.Status.AWAITING_PAYMENT, orders().find(buyer, id).status());
        payments().applySimulatedResult(id, BigDecimal.TEN, true);
        assertEquals(
                PaymentRecord.Capture.SUCCEEDED,
                payments().beginOnline(buyer, id).orElseThrow().capture());
        assertEquals(
                PaymentRecord.Work.NONE, payments().processPending(id).orElseThrow().settlement());
        assertThrows(
                IllegalStateException.class, () -> orders().requestCancellation(buyer, id, "Paid"));
        assertThrows(SecurityException.class, () -> orders().confirmReceipt(seller, id));
        orders().confirmReceipt(buyer, id);
        failNext.set(PaymentChannel.Operation.SETTLE);
        assertEquals(
                PaymentRecord.Work.FAILED,
                payments().processPending(id).orElseThrow().settlement());
        assertEquals(
                PaymentRecord.Work.SUCCEEDED,
                payments().retry(admin, id).orElseThrow().settlement());
        orders().confirmReceipt(buyer, id);
        payments().retry(admin, id);
        assertEquals(1, effects(id, "SETTLE"));
        assertEquals(0, stock(item).activeTradeCount());
    }

    @Test
    void offlineConfirmationWorksInBothOrdersWithoutSimulatedFunds() {
        Product item = publish(2, false, TradeTerms.Confirmation.SKIPPED);
        var meetup =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.IN_PERSON), TradeTerms.Delivery.MEETUP);
        UUID first = reserveAndAccept(item, meetup);
        final UUID second = reserveAndAccept(item, meetup);
        assertThrows(SecurityException.class, () -> payments().confirmOffline(buyer, first));
        assertEquals(
                MarketOrder.Status.AWAITING_DELIVERY,
                orders().confirmReceipt(buyer, first).status());
        assertEquals(
                MarketOrder.Status.COMPLETED, payments().confirmOffline(seller, first).status());
        assertEquals(
                MarketOrder.Status.AWAITING_DELIVERY,
                payments().confirmOffline(seller, second).status());
        assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, second).status());
        assertTrue(payments().processPending(first).isEmpty());
        assertTrue(payments().processPending(second).isEmpty());
        assertEquals(0, stock(item).activeTradeCount());
    }

    private UUID reserveAndAccept(Product item, TradeTerms.Option option) {
        UUID id = reservations().reserve(buyer, request(item, option, 1)).identity().id();
        orders().accept(seller, id);
        return id;
    }

    private int effects(UUID order, String operation) {
        return sql.queryForObject(
                """
                SELECT COUNT(*) FROM simulated_fund_effect WHERE order_id = ? AND operation = ?
                """,
                Integer.class,
                order.toString(),
                operation);
    }

    private PaymentService payments() {
        return app.getBean(PaymentService.class);
    }

    @Test
    void twentyCompetingBuyersOnlyReserveOneItemAndReplayDoesNotDeductAgain() throws Exception {
        Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        var buyers = new ArrayList<Long>();
        for (int index = 0; index < 20; index++) {
            buyers.add(account());
        }
        var request = request(item, online(TradeTerms.Delivery.MEETUP), 1);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(20);
        try {
            List<Future<MarketOrder>> results = new ArrayList<>();
            for (long user : buyers) {
                results.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    try {
                                        return reservations().reserve(user, request);
                                    } catch (IllegalStateException unavailable) {
                                        return null;
                                    }
                                }));
            }
            start.countDown();
            var winners = new ArrayList<MarketOrder>();
            for (var result : results) {
                var order = result.get(20, TimeUnit.SECONDS);
                if (order != null) {
                    winners.add(order);
                }
            }
            assertEquals(1, winners.size());
            var winner = winners.get(0).identity();
            assertEquals(
                    winner.id(), reservations().reserve(winner.buyerId(), request).identity().id());
            assertEquals(0, stock(item).details().availableQuantity());
            assertEquals(1, stock(item).activeTradeCount());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void invalidReservationLeavesNoOrderAndPublishedRevisionCannotBeUsedAfterEdit() {
        Product item = publish(2, false, TradeTerms.Confirmation.SKIPPED);
        assertThrows(
                IllegalArgumentException.class,
                () -> reservations().reserve(buyer, request(item, null, 1)));
        assertThrows(
                SecurityException.class,
                () ->
                        reservations()
                                .reserve(
                                        seller,
                                        request(item, online(TradeTerms.Delivery.MEETUP), 1)));
        assertThrows(
                IllegalStateException.class,
                () ->
                        reservations()
                                .reserve(
                                        buyer,
                                        new ReservationService.Request(
                                                UUID.randomUUID(),
                                                item.id(),
                                                item.version(),
                                                BigDecimal.ONE,
                                                1,
                                                online(TradeTerms.Delivery.MEETUP))));
        assertEquals(2, stock(item).details().availableQuantity());
        assertTrue(orders().history(buyer, 20, 0).isEmpty());
        app.getBean(ProductService.class).revise(seller, item.id(), item.version(), item.details());
        assertThrows(
                IllegalStateException.class,
                () ->
                        reservations()
                                .reserve(
                                        buyer,
                                        request(item, online(TradeTerms.Delivery.MEETUP), 1)));
    }

    @Test
    void negotiationSurvivesRestartAndBothConfirmationsMustUseTheLatestVersion() {
        Product item = publish(3, false, TradeTerms.Confirmation.REQUIRED);
        var order = reservations().reserve(buyer, request(item, null, 2));
        UUID id = order.identity().id();
        assertThrows(SecurityException.class, () -> orders().accept(buyer, id));
        orders().accept(seller, id);
        orders().propose(buyer, id, online(TradeTerms.Delivery.MEETUP));
        orders().confirm(buyer, id, 1);
        orders().propose(seller, id, online(TradeTerms.Delivery.PLATFORM));
        clock.advance(Duration.ofHours(25));
        assertFalse(orders().expire(id));
        app.close();
        connect();
        assertEquals(new BigDecimal("20.00"), orders().find(buyer, id).snapshot().total());
        assertThrows(IllegalStateException.class, () -> orders().confirm(seller, id, 1));
        assertEquals(MarketOrder.Status.NEGOTIATING, orders().confirm(seller, id, 2).status());
        var accepted = orders().confirm(buyer, id, 2);
        assertEquals(clock.instant().plus(Duration.ofMinutes(30)), accepted.paymentDeadline());
        assertEquals(accepted.paymentDeadline(), orders().accept(seller, id).paymentDeadline());
        assertThrows(SecurityException.class, () -> orders().find(admin, id));
    }

    @Test
    void cancellationNeedsAnAnswerAndDeadlineAndReplayNeverReleaseStockTwice() {
        Product item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        UUID id =
                reservations()
                        .reserve(buyer, request(item, online(TradeTerms.Delivery.MEETUP), 2))
                        .identity()
                        .id();
        orders().requestCancellation(buyer, id, "Change of plans");
        var request = orders().cancellation(seller, id).orElseThrow();
        assertThrows(
                SecurityException.class,
                () -> orders().answerCancellation(buyer, id, request.id(), true));
        orders().answerCancellation(seller, id, request.id(), false);
        assertEquals(1, stock(item).details().availableQuantity());
        orders().requestCancellation(seller, id, "Unavailable");
        var second = orders().cancellation(buyer, id).orElseThrow();
        for (int retry = 0; retry < 10; retry++) {
            assertEquals(
                    MarketOrder.Status.CANCELLED,
                    orders().answerCancellation(buyer, id, second.id(), true).status());
        }
        assertEquals(3, stock(item).details().availableQuantity());
        UUID expiring =
                reservations()
                        .reserve(buyer, request(item, online(TradeTerms.Delivery.MEETUP), 1))
                        .identity()
                        .id();
        clock.advance(Duration.ofHours(24));
        assertEquals(MarketOrder.Status.CANCELLED, orders().accept(seller, expiring).status());
        assertFalse(orders().expire(expiring));
        assertEquals(3, stock(item).details().availableQuantity());
    }

    @Test
    void cancelledOrderRejectsOldAcceptanceAndPlanConfirmation() {
        Product item = publish(1, false, TradeTerms.Confirmation.REQUIRED);
        UUID id = reservations().reserve(buyer, request(item, null, 1)).identity().id();
        orders().accept(seller, id);
        orders().propose(buyer, id, online(TradeTerms.Delivery.MEETUP));
        orders().confirm(buyer, id, 1);
        orders().confirm(seller, id, 1);
        orders().requestCancellation(buyer, id, "No longer needed");
        var request = orders().cancellation(seller, id).orElseThrow();
        orders().answerCancellation(seller, id, request.id(), true);

        assertThrows(IllegalStateException.class, () -> orders().accept(seller, id));
        assertThrows(IllegalStateException.class, () -> orders().confirm(buyer, id, 1));
        assertEquals(1, stock(item).details().availableQuantity());
    }

    @Test
    void restrictsReportedProductWithoutDiscardingTheExistingPaidOrder() {
        var item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        var selection = online(TradeTerms.Delivery.MEETUP);
        var reservation = request(item, selection, 1);
        UUID order = reservations().reserve(buyer, reservation).identity().id();
        orders().accept(seller, order);
        payments().beginOnline(buyer, order).orElseThrow();
        payments().applySimulatedResult(order, new BigDecimal("10.00"), true);

        var moderation = app.getBean(ModerationService.class);
        var evidence = List.of(new ProductImage("reports/test.png", "image/png", 120));
        final var productReport =
                moderation.submit(
                        buyer,
                        new Report.Submission(
                                new Report.Target(Report.TargetType.PRODUCT, item.id()),
                                Report.Category.DESCRIPTION_MISMATCH,
                                "Wrong edition",
                                evidence));
        var tradeReport =
                new Report.Submission(
                        new Report.Target(Report.TargetType.ORDER, order),
                        Report.Category.TRADE_CONDUCT,
                        "Pickup instructions unclear",
                        List.of());
        assertThrows(SecurityException.class, () -> moderation.submit(courier, tradeReport));
        final var filedTrade = moderation.submit(seller, tradeReport);
        assertEquals(tradeReport, moderation.myReports(seller, 10, 0).get(0).submission());
        assertEquals(evidence, moderation.myReports(buyer, 10, 0).get(0).submission().evidence());
        assertEquals(2, moderation.pendingReports(admin, 10, 0).size());
        assertThrows(
                SecurityException.class,
                () ->
                        moderation.review(
                                buyer,
                                productReport.id(),
                                Report.Decision.RESTRICT_PRODUCT,
                                "Unverified decision"));
        moderation.review(
                admin, filedTrade.id(), Report.Decision.DISMISS, "Instructions clarified");
        moderation.review(
                admin, productReport.id(), Report.Decision.RESTRICT_PRODUCT, "Evidence verified");
        assertTrue(moderation.pendingReports(admin, 10, 0).isEmpty());
        assertEquals(
                "Evidence verified", moderation.myReports(buyer, 10, 0).get(0).review().reason());
        assertThrows(
                IllegalStateException.class,
                () ->
                        moderation.review(
                                admin,
                                productReport.id(),
                                Report.Decision.DISMISS,
                                "Duplicate review"));
        assertThrows(
                IllegalStateException.class,
                () -> reservations().reserve(courier, request(stock(item), selection, 1)));
        assertEquals(order, reservations().reserve(buyer, reservation).identity().id());
        assertEquals(
                PaymentRecord.Capture.SUCCEEDED,
                sql.queryForObject(
                        "SELECT capture_state FROM order_payment WHERE order_id = ?",
                        (row, index) -> PaymentRecord.Capture.valueOf(row.getString(1)),
                        order.toString()));
        assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, order).status());
    }

    @Test
    void adjustsAndReleasesAccountLimitsAndLetsTimedLimitsExpire() {
        var item = publish(4, false, TradeTerms.Confirmation.SKIPPED);
        final var selection = online(TradeTerms.Delivery.MEETUP);
        var moderation = app.getBean(ModerationService.class);
        var firstEnd = clock.instant().plus(Duration.ofHours(1));
        assertThrows(
                SecurityException.class,
                () -> moderation.restrict(buyer, seller, firstEnd, "No authority"));
        moderation.restrict(admin, seller, firstEnd, "Verified violation");
        var productsService = app.getBean(ProductService.class);
        var draft = productsService.createDraft(seller, item.details());
        products.add(draft.id());
        assertThrows(
                SecurityException.class,
                () -> productsService.submitForReview(seller, draft.id(), draft.version()));
        assertThrows(
                SecurityException.class,
                () -> reservations().reserve(buyer, request(stock(item), selection, 1)));
        clock.advance(Duration.ofMinutes(1));
        moderation.restrict(admin, seller, firstEnd.plus(Duration.ofHours(1)), "Extended");
        assertThrows(
                SecurityException.class, () -> moderation.release(seller, seller, "Self release"));
        clock.advance(Duration.ofMinutes(1));
        moderation.release(admin, seller, "Seller corrected the listing");
        assertEquals(
                List.of("Seller corrected the listing", "Extended"),
                moderation.accountHistory(admin, seller, 10, 0).stream()
                        .map(limit -> limit.release().reason())
                        .toList());
        assertEquals(
                Product.Status.PENDING_REVIEW,
                productsService.submitForReview(seller, draft.id(), draft.version()).status());

        moderation.restrict(admin, buyer, firstEnd, "Account under review");
        assertThrows(
                SecurityException.class,
                () -> reservations().reserve(buyer, request(stock(item), selection, 1)));
        clock.advance(Duration.between(clock.instant(), firstEnd));
        assertEquals(
                MarketOrder.Status.AWAITING_SELLER,
                reservations().reserve(buyer, request(stock(item), selection, 1)).status());
    }

    @Test
    void totalsUseCompletionTimeAndOnlySuccessfulRefunds() {
        var item = publish(5, false, TradeTerms.Confirmation.SKIPPED);
        var from = clock.instant();
        final var until = from.plus(Duration.ofHours(1));
        UUID completed = completedOnline(item, 3);
        var selection = online(TradeTerms.Delivery.MEETUP);
        var cancelled = reservations().reserve(buyer, request(stock(item), selection, 1));
        orders().reject(seller, cancelled.identity().id());
        reservations().reserve(courier, request(stock(item), selection, 1));
        var gift = publish(2, true, TradeTerms.Confirmation.SKIPPED);
        var meetup = new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.MEETUP);
        UUID giftOrder = reserveAndAccept(gift, meetup);
        orders().confirmReceipt(buyer, giftOrder);

        var statistics = app.getBean(TradeStatisticsService.class);
        UUID first = acceptedReturn(completed, 1);
        final UUID second = acceptedReturn(completed, 1);
        assertEquals(0, statistics.forSeller(seller, from, until).returnedQuantity());
        failNextReturn.set(ReturnFundsChannel.Operation.REFUND);
        assertEquals(
                "ONLINE_REFUND_FAILED",
                afterSale().processSimulatedRefund(completed, first).refundFailure());
        assertEquals(0, statistics.forSeller(seller, from, until).returnedQuantity());
        assertEquals(
                Status.REFUNDED,
                afterSale().retrySimulatedRefund(admin, completed, first).status());
        afterSale().retrySimulatedRefund(admin, completed, first);

        var totals = statistics.forSeller(seller, from, until);
        assertEquals(3, totals.soldQuantity());
        assertEquals(new BigDecimal("30.00"), totals.saleAmount());
        assertEquals(1, totals.returnedQuantity());
        assertEquals(new BigDecimal("10.00"), totals.refundAmount());
        assertEquals(2, totals.netSoldQuantity());
        assertEquals(new BigDecimal("20.00"), totals.netSaleAmount());
        assertEquals(1, totals.giftQuantity());
        assertEquals(totals, statistics.forPlatform(admin, seller, from, until));
        assertEquals(totals, statistics.forPlatform(admin, null, from, until));
        assertEquals(0, statistics.forSeller(buyer, from, until).soldQuantity());
        assertEquals(0, statistics.forSeller(seller, null, from).soldQuantity());
        assertThrows(
                SecurityException.class, () -> statistics.forPlatform(seller, null, from, until));

        afterSale().processSimulatedRefund(completed, second);
        assertEquals(3, statistics.forSeller(seller, from, until).soldQuantity());
        assertEquals(2, statistics.forSeller(seller, from, until).returnedQuantity());
    }

    @Test
    void preservesFailedAttemptsAndOneAutomaticReminderWithRestrictedVisibility() {
        var item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        UUID order = completedOffline(item, 3);
        final var request = afterSale().submit(buyer, order, UUID.randomUUID(), 1, "Wrong edition");
        var at = clock.instant();
        assertThrows(SecurityException.class, () -> orders().accept(courier, order));
        var audit = app.getBean(AuditQueryService.class);
        var denied =
                new AuditQuery(
                        courier,
                        at,
                        at.plusSeconds(1),
                        OperationLog.Action.ORDER_ACCEPTED,
                        order,
                        20,
                        0);
        var failure = audit.search(admin, denied).get(0);
        assertEquals(OperationLog.Result.REJECTED, failure.result());
        assertTrue(failure.reason().contains("seller"));
        assertTrue(audit.search(buyer, denied).isEmpty());
        assertEquals(List.of(failure), audit.search(courier, denied));

        var reminder =
                new AuditQuery(
                        null,
                        null,
                        null,
                        OperationLog.Action.AFTER_SALE_OVERDUE_REMINDER,
                        order,
                        20,
                        0);
        var job = app.getBean(AfterSaleReminderJob.class);
        job.remindOverdueReplies();
        assertTrue(audit.search(admin, reminder).isEmpty());
        clock.advance(Duration.ofHours(48));
        job.remindOverdueReplies();
        job.remindOverdueReplies();
        var reminders = audit.search(seller, reminder);
        assertEquals(1, reminders.size());
        assertEquals(request.claim().id().toString(), reminders.get(0).subjectId());
        assertNull(reminders.get(0).actorId());
        assertTrue(audit.search(anotherCourier, reminder).isEmpty());
        assertEquals(Status.AWAITING_SELLER, afterSale().forOrder(buyer, order).get(0).status());
        clock.advance(Duration.ofDays(180));
        assertEquals(List.of(failure), audit.search(admin, denied));
    }

    @Test
    void concurrentReservationReplaysCreateOneOrderAndDeductStockOnce() throws Exception {
        var item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        var request = request(item, online(TradeTerms.Delivery.MEETUP), 2);

        var ids = concurrently(24, index -> reservations().reserve(buyer, request).identity().id());

        assertEquals(1, Set.copyOf(ids).size());
        assertEquals(1, orders().history(buyer, 20, 0).size());
        assertEquals(1, stock(item).details().availableQuantity());
        assertEquals(1, stock(item).activeTradeCount());
    }

    @Test
    void concurrentReuseOfRequestIdForDifferentProductsCreatesOnlyOneOrder() throws Exception {
        var first = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        var second = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        var selection = online(TradeTerms.Delivery.MEETUP);
        var request = request(first, selection, 1);
        var conflicting =
                new ReservationService.Request(
                        request.requestId(),
                        second.id(),
                        second.version(),
                        request.price(),
                        request.quantity(),
                        selection);

        var results =
                concurrently(
                        2,
                        index -> {
                            try {
                                reservations().reserve(buyer, index == 0 ? request : conflicting);
                                return true;
                            } catch (IllegalArgumentException duplicate) {
                                assertEquals(
                                        "Request ID already belongs to a different reservation",
                                        duplicate.getMessage());
                                return false;
                            }
                        });

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, orders().history(buyer, 20, 0).size());
        assertEquals(
                1,
                stock(first).details().availableQuantity()
                        + stock(second).details().availableQuantity());
        assertEquals(1, stock(first).activeTradeCount() + stock(second).activeTradeCount());
    }

    @Test
    void concurrentAcceptAndRejectPreserveOneSellerDecision() throws Exception {
        var item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        var request = request(item, online(TradeTerms.Delivery.MEETUP), 1);
        var id = reservations().reserve(buyer, request).identity().id();

        var results =
                concurrently(
                        2,
                        index -> {
                            try {
                                if (index == 0) {
                                    orders().accept(seller, id);
                                } else {
                                    orders().reject(seller, id);
                                }
                                return true;
                            } catch (IllegalStateException alreadyHandled) {
                                return false;
                            }
                        });

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        var accepted = results.get(0);
        assertEquals(
                accepted ? MarketOrder.Status.AWAITING_PAYMENT : MarketOrder.Status.CANCELLED,
                orders().find(buyer, id).status());
        assertEquals(accepted ? 0 : 1, stock(item).details().availableQuantity());
        assertEquals(accepted ? 1 : 0, stock(item).activeTradeCount());
    }

    @Test
    void concurrentPaymentReceiptAndSettlementRetriesEachApplyOnce() throws Exception {
        var item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        var id = reserveAndAccept(item, online(TradeTerms.Delivery.MEETUP));

        var captures =
                concurrently(
                        20,
                        index -> {
                            var payment = payments().beginOnline(buyer, id).orElseThrow();
                            return payments()
                                    .applySimulatedResult(id, payment.amount(), true)
                                    .capture();
                        });
        assertEquals(Set.of(PaymentRecord.Capture.SUCCEEDED), Set.copyOf(captures));
        assertEquals(1, effects(id, "CAPTURE"));

        var completions = concurrently(12, index -> orders().confirmReceipt(buyer, id).status());
        assertEquals(Set.of(MarketOrder.Status.COMPLETED), Set.copyOf(completions));
        assertEquals(0, stock(item).activeTradeCount());

        var settlements =
                concurrently(20, index -> payments().processPending(id).orElseThrow().settlement());
        assertEquals(Set.of(PaymentRecord.Work.SUCCEEDED), Set.copyOf(settlements));
        assertEquals(1, effects(id, "SETTLE"));
        assertEquals(0, effects(id, "REFUND"));
    }

    @Test
    void concurrentSettlementAndRepeatedPartialRefundKeepTheSameNetAmount() throws Exception {
        var item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
        var id = completedOnline(item, 3);
        var claim = acceptedReturn(id, 1);

        var outcomes =
                concurrently(
                        16,
                        index ->
                                index % 2 == 0
                                        ? payments()
                                                .processPending(id)
                                                .orElseThrow()
                                                .settlement()
                                                .name()
                                        : afterSale()
                                                .processSimulatedRefund(id, claim)
                                                .status()
                                                .name());
        assertTrue(outcomes.contains(PaymentRecord.Work.SUCCEEDED.name()));

        if (afterSale().forOrder(buyer, id).get(0).status() == Status.REFUNDING) {
            concurrently(
                    12,
                    index -> afterSale().confirmSimulatedSellerFunds(seller, id, claim).status());
        }
        var refunds =
                concurrently(16, index -> afterSale().processSimulatedRefund(id, claim).status());
        assertEquals(Set.of(Status.REFUNDED), Set.copyOf(refunds));
        assertEquals(1, effects(id, "SETTLE"));
        assertEquals(1, returnEffects(id, "REFUND"));
        assertEquals(1, countActions(id, claim, AfterSaleStore.Action.REFUNDED_ONLINE));
        assertEquals(
                new BigDecimal("10.00"),
                app.getBean(SimulatedReturnFundsChannel.class).totalRefunded(id));
        assertNetSettlement(id);
    }

    private void assertNetSettlement(UUID order) {
        var settled =
                sql.queryForObject(
                        """
                SELECT amount FROM simulated_fund_effect WHERE order_id = ? AND operation = 'SETTLE'
                """,
                        BigDecimal.class,
                        order.toString());
        var returned =
                sql.queryForObject(
                        """
                SELECT COALESCE(SUM(amount), 0.00) FROM simulated_return_fund_effect
                WHERE order_id = ? AND operation = 'SELLER_RETURN'
                """,
                        BigDecimal.class,
                        order.toString());
        assertEquals(new BigDecimal("20.00"), settled.subtract(returned));
        assertTrue(returnEffects(order, "SELLER_RETURN") <= 1);
    }

    @Test
    void concurrentModerationAndReservationRespectTheProductLock() throws Exception {
        var item = publish(2, false, TradeTerms.Confirmation.SKIPPED);
        var moderation = app.getBean(ModerationService.class);
        var report =
                moderation.submit(
                        buyer,
                        new Report.Submission(
                                new Report.Target(Report.TargetType.PRODUCT, item.id()),
                                Report.Category.DESCRIPTION_MISMATCH,
                                "Edition differs",
                                List.of()));
        var selection = online(TradeTerms.Delivery.MEETUP);
        var request = request(item, selection, 1);

        var outcomes =
                concurrently(
                        2,
                        index -> {
                            if (index == 0) {
                                moderation.review(
                                        admin,
                                        report.id(),
                                        Report.Decision.RESTRICT_PRODUCT,
                                        "Edition confirmed");
                                return true;
                            }
                            try {
                                reservations().reserve(buyer, request);
                                return true;
                            } catch (IllegalStateException restricted) {
                                assertEquals(
                                        "New reservations are restricted for this product",
                                        restricted.getMessage());
                                return false;
                            }
                        });

        var reserved = outcomes.get(1);
        assertEquals(reserved ? 1 : 2, stock(item).details().availableQuantity());
        assertEquals(reserved ? 1 : 0, orders().history(buyer, 20, 0).size());
        assertThrows(
                IllegalStateException.class,
                () -> reservations().reserve(buyer, request(stock(item), selection, 1)));
        assertEquals(
                Report.Decision.RESTRICT_PRODUCT,
                moderation.myReports(buyer, 10, 0).get(0).review().decision());
    }

    @Test
    void concurrentOverdueWorkersWriteOneReminder() throws Exception {
        var item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        var id = completedOffline(item, 1);
        var claim = afterSale().submit(buyer, id, UUID.randomUUID(), 1, "Wrong edition");
        clock.advance(Duration.ofHours(48));

        var reminders =
                concurrently(12, index -> afterSale().remindOverdueReply(id, claim.claim().id()));

        assertEquals(1, reminders.stream().filter(Boolean::booleanValue).count());
        var query =
                new AuditQuery(
                        null,
                        null,
                        null,
                        OperationLog.Action.AFTER_SALE_OVERDUE_REMINDER,
                        id,
                        20,
                        0);
        var entries = app.getBean(AuditQueryService.class).search(seller, query);
        assertEquals(1, entries.size());
        assertNull(entries.get(0).actorId());
        assertEquals(Status.AWAITING_SELLER, afterSale().forOrder(buyer, id).get(0).status());
    }

    private static <T> List<T> concurrently(int workers, IntFunction<T> action) throws Exception {
        var ready = new CountDownLatch(workers);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(workers);
        try {
            var pending = new ArrayList<Future<T>>(workers);
            for (int index = 0; index < workers; index++) {
                int worker = index;
                pending.add(
                        pool.submit(
                                () -> {
                                    ready.countDown();
                                    start.await();
                                    return action.apply(worker);
                                }));
            }
            assertTrue(
                    ready.await(10, TimeUnit.SECONDS), "The workers did not reach the start gate");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            start.countDown();
            var results = new ArrayList<T>(workers);
            for (var result : pending) {
                long remaining = Math.max(0, deadline - System.nanoTime());
                results.add(result.get(remaining, TimeUnit.NANOSECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "Workers did not stop");
        }
    }

    @Test
    void skipAcceptanceRequiresSkippingConfirmationInJavaAndMysql() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new TradeTerms(
                                TradeTerms.Type.SALE,
                                BigDecimal.TEN,
                                TradeTerms.AfterSale.SUPPORTED,
                                TradeTerms.Confirmation.REQUIRED,
                                Set.of(),
                                Set.of(),
                                TradeTerms.Acceptance.SKIPPED));
        var published = publish(1, false, TradeTerms.Confirmation.REQUIRED);
        var violation =
                assertThrows(
                        DataAccessException.class,
                        () ->
                                sql.update(
                                        "UPDATE market_product SET acceptance_mode = 'SKIPPED'"
                                                + " WHERE id = ?",
                                        published.id().toString()));
        assertTrue(
                violation
                        .getMostSpecificCause()
                        .getMessage()
                        .contains("ck_market_product_acceptance"));
    }

    @Test
    void skipAcceptanceStartsOnlinePaymentImmediatelyAndReplaysShareTheDeadline() throws Exception {
        var item = publishWithoutAcceptance(TradeTerms.Type.SALE, 2);
        var request = request(item, online(TradeTerms.Delivery.MEETUP), 1);
        var orders = concurrently(16, index -> reservations().reserve(buyer, request));
        var order = orders.get(0);
        var id = order.identity().id();

        assertTrue(
                orders.stream()
                        .allMatch(
                                replay ->
                                        replay.identity().id().equals(id)
                                                && replay.status()
                                                        == MarketOrder.Status.AWAITING_PAYMENT));
        assertEquals(1, stock(item).details().availableQuantity());
        assertEquals(1, stock(item).activeTradeCount());
        assertEquals(clock.instant(), order.progress().acceptedAt());
        assertEquals(clock.instant().plus(Duration.ofMinutes(30)), order.paymentDeadline());
        assertNull(order.acceptanceDeadline());
        assertEquals(0, effects(id, "CAPTURE"));
        assertEquals(order.paymentDeadline(), orders().find(buyer, id).paymentDeadline());
        assertEquals(
                TradeTerms.Acceptance.SKIPPED,
                orders().find(buyer, id).snapshot().terms().acceptance());
        assertEquals(
                order.snapshot().total(), payments().beginOnline(buyer, id).orElseThrow().amount());

        clock.advance(Duration.ofMinutes(30));
        assertTrue(orders().expire(id));
        assertEquals(2, stock(item).details().availableQuantity());
        assertEquals(MarketOrder.Status.CANCELLED, reservations().reserve(buyer, request).status());
    }

    @Test
    void skipAcceptanceUsesSelectedOfflinePaymentOrGiftDeliveryWithoutCapture() {
        var sale = publishWithoutAcceptance(TradeTerms.Type.SALE, 1);
        var offline =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.IN_PERSON), TradeTerms.Delivery.MEETUP);
        var order = reservations().reserve(buyer, request(sale, offline, 1));
        assertEquals(MarketOrder.Status.AWAITING_DELIVERY, order.status());
        assertEquals(TradeTerms.Payment.IN_PERSON, order.paymentMethod());
        assertNull(order.paymentDeadline());
        assertEquals(0, effects(order.identity().id(), "CAPTURE"));

        var gift = publishWithoutAcceptance(TradeTerms.Type.GIFT, 1);
        var meetup = new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.MEETUP);
        var delivery = reservations().reserve(buyer, request(gift, meetup, 1));
        assertEquals(MarketOrder.Status.AWAITING_DELIVERY, delivery.status());
        assertNull(delivery.paymentMethod());
        assertNull(delivery.paymentDeadline());
    }

    @Test
    void legacyOrderSnapshotWithoutAcceptanceStillWaitsForSeller() {
        var item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
        var reserved =
                reservations().reserve(buyer, request(item, online(TradeTerms.Delivery.MEETUP), 1));
        UUID id = reserved.identity().id();
        sql.update(
                """
                UPDATE market_order SET snapshot = JSON_REMOVE(snapshot, '$.terms.acceptance')
                WHERE id = ?
                """,
                id.toString());

        var legacy = orders().find(buyer, id);
        assertEquals(TradeTerms.Acceptance.REQUIRED, legacy.snapshot().terms().acceptance());
        assertEquals(MarketOrder.Status.AWAITING_SELLER, legacy.status());
        assertEquals(MarketOrder.Status.AWAITING_PAYMENT, orders().accept(seller, id).status());
    }

    private Product publishWithoutAcceptance(TradeTerms.Type type, int quantity) {
        boolean gift = type == TradeTerms.Type.GIFT;
        var terms =
                new TradeTerms(
                        type,
                        gift ? BigDecimal.ZERO : BigDecimal.TEN,
                        gift ? null : TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        gift
                                ? Set.of()
                                : Set.of(TradeTerms.Payment.ONLINE, TradeTerms.Payment.IN_PERSON),
                        Set.of(TradeTerms.Delivery.MEETUP),
                        TradeTerms.Acceptance.SKIPPED);
        var details =
                new ProductDetails(
                        "Direct purchase sample",
                        "Unused demo item",
                        "Books",
                        ProductDetails.Condition.NEW_UNUSED,
                        null,
                        List.of(),
                        quantity,
                        terms);
        var service = app.getBean(ProductService.class);
        var pending = service.submitNewListing(seller, details);
        products.add(pending.id());
        return service.review(admin, pending.id(), pending.version(), ReviewDecision.approval());
    }

    private long account() {
        String email = UUID.randomUUID() + "@example.edu";
        sql.update(
                "INSERT INTO market_user (email, email_verified_at) VALUES (?, CURRENT_TIMESTAMP)",
                email);
        long id =
                sql.queryForObject("SELECT id FROM market_user WHERE email = ?", Long.class, email);
        users.add(id);
        return id;
    }

    private Product publish(int quantity, boolean gift, TradeTerms.Confirmation confirmation) {
        return publish(quantity, gift, confirmation, TradeTerms.AfterSale.SUPPORTED);
    }

    private Product publish(
            int quantity,
            boolean gift,
            TradeTerms.Confirmation confirmation,
            TradeTerms.AfterSale afterSale) {
        var payments =
                gift || confirmation == TradeTerms.Confirmation.REQUIRED
                        ? Set.<TradeTerms.Payment>of()
                        : Set.of(TradeTerms.Payment.ONLINE, TradeTerms.Payment.IN_PERSON);
        var deliveries =
                confirmation == TradeTerms.Confirmation.REQUIRED
                        ? Set.<TradeTerms.Delivery>of()
                        : Set.of(TradeTerms.Delivery.MEETUP, TradeTerms.Delivery.PLATFORM);
        var terms =
                new TradeTerms(
                        gift ? TradeTerms.Type.GIFT : TradeTerms.Type.SALE,
                        gift ? BigDecimal.ZERO : BigDecimal.TEN,
                        gift ? null : afterSale,
                        confirmation,
                        payments,
                        deliveries);
        var details =
                new ProductDetails(
                        "Book",
                        "New copy",
                        "Books",
                        ProductDetails.Condition.NEW_UNUSED,
                        null,
                        List.of(),
                        quantity,
                        terms);
        var service = app.getBean(ProductService.class);
        var draft = service.createDraft(seller, details);
        products.add(draft.id());
        var pending = service.submitForReview(seller, draft.id(), draft.version());
        return service.review(admin, pending.id(), pending.version(), ReviewDecision.approval());
    }

    private ReservationService.Request request(
            Product item, TradeTerms.Option selection, int count) {
        return new ReservationService.Request(
                UUID.randomUUID(),
                item.id(),
                item.version(),
                item.details().terms().unitPrice(),
                count,
                selection);
    }

    private static TradeTerms.Option online(TradeTerms.Delivery delivery) {
        return new TradeTerms.Option(Optional.of(TradeTerms.Payment.ONLINE), delivery);
    }

    private Product stock(Product item) {
        return app.getBean(ProductStore.class).find(item.id()).orElseThrow();
    }

    private ReservationService reservations() {
        return app.getBean(ReservationService.class);
    }

    private OrderService orders() {
        return app.getBean(OrderService.class);
    }

    private final class TestReturnFunds implements ReturnFundsChannel {
        private final ReturnFundsChannel delegate;

        private TestReturnFunds(ReturnFundsChannel delegate) {
            this.delegate = delegate;
        }

        @Override
        public BigDecimal totalRefunded(UUID orderId) {
            return delegate.totalRefunded(orderId);
        }

        @Override
        public boolean recorded(UUID orderId, UUID requestId, Operation operation) {
            return delegate.recorded(orderId, requestId, operation);
        }

        @Override
        public PaymentChannel.Result execute(
                UUID orderId, UUID requestId, Operation operation, BigDecimal amount) {
            if (failNextReturn.compareAndSet(operation, null)) {
                return PaymentChannel.Result.FAILED;
            }
            return delegate.execute(orderId, requestId, operation, amount);
        }
    }

    private static final class TestClock extends Clock {
        private final AtomicReference<Instant> time =
                new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));

        void advance(Duration duration) {
            time.updateAndGet(now -> now.plus(duration));
        }

        @Override
        public Instant instant() {
            return time.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant(), zone);
        }
    }
}
