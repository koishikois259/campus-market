package cn.campusmarket.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.administration.domain.AccountRestriction;
import cn.campusmarket.administration.domain.Report;
import cn.campusmarket.administration.domain.TradeStatistics;
import cn.campusmarket.aftersale.domain.AfterSaleRequest;
import cn.campusmarket.aftersale.domain.ReturnEligibility;
import cn.campusmarket.audit.application.AuditQuery;
import cn.campusmarket.delivery.domain.DeliveryIssue;
import cn.campusmarket.delivery.domain.DeliveryTask;
import cn.campusmarket.order.domain.CancellationRequest;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.order.domain.OrderSnapshot;
import cn.campusmarket.order.domain.TradeProposal;
import cn.campusmarket.product.application.ProductQuery;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ProductImage;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DomainRulesEdgeCaseTest {
    private static final Instant T0 = Instant.parse("2026-05-01T08:00:00Z");

    @Test
    void orderSnapshotValidatesQuantityAndSelectionAgainstConfirmationMode() {
        var skippedTerms =
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        new BigDecimal("19.50"),
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE),
                        Set.of(TradeTerms.Delivery.MEETUP));
        var onlineMeetup =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.ONLINE), TradeTerms.Delivery.MEETUP);
        var offlineMeetup =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.IN_PERSON), TradeTerms.Delivery.MEETUP);

        assertThrows(
                IllegalArgumentException.class,
                () -> new OrderSnapshot("Book", 1, 0, skippedTerms, onlineMeetup));
        assertThrows(
                IllegalArgumentException.class,
                () -> new OrderSnapshot("Book", 1, 1, skippedTerms, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new OrderSnapshot("Book", 1, 1, skippedTerms, offlineMeetup));

        var snapshot = new OrderSnapshot("Book", 2, 3, skippedTerms, onlineMeetup);
        assertEquals(new BigDecimal("58.50"), snapshot.total());

        var negotiatedTerms =
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        new BigDecimal("30.00"),
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.REQUIRED,
                        Set.of(),
                        Set.of());
        assertThrows(
                IllegalArgumentException.class,
                () -> new OrderSnapshot("Headset", 1, 1, negotiatedTerms, onlineMeetup));
        assertEquals(
                new BigDecimal("60.00"),
                new OrderSnapshot("Headset", 1, 2, negotiatedTerms, null).total());
    }

    @Test
    void tradeProposalTracksVersionsAndIdempotentConfirmations() {
        var onlineMeetup =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.ONLINE), TradeTerms.Delivery.MEETUP);
        var first = TradeProposal.next(null, onlineMeetup);
        assertEquals(1, first.version());
        assertFalse(first.agreed());

        var buyerConfirmed = first.confirm(1, true, T0);
        assertEquals(T0, buyerConfirmed.buyerConfirmedAt());
        assertNull(buyerConfirmed.sellerConfirmedAt());
        assertEquals(T0, buyerConfirmed.confirm(1, true, T0.plusSeconds(30)).buyerConfirmedAt());

        assertThrows(
                IllegalStateException.class,
                () -> buyerConfirmed.confirm(2, false, T0.plusSeconds(10)));

        var offlineMeetup =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.IN_PERSON), TradeTerms.Delivery.MEETUP);
        var second = TradeProposal.next(buyerConfirmed, offlineMeetup);
        assertEquals(2, second.version());
        assertNull(second.buyerConfirmedAt());
        assertNull(second.sellerConfirmedAt());

        var agreed =
                second.confirm(2, false, T0.plusSeconds(20)).confirm(2, true, T0.plusSeconds(40));
        assertTrue(agreed.agreed());
        assertEquals(T0.plusSeconds(20), agreed.sellerConfirmedAt());
        assertEquals(T0.plusSeconds(40), agreed.buyerConfirmedAt());
    }

    @Test
    void marketOrderEnforcesDeadlinesIdempotencyAndStockReturnRules() {
        var directTerms =
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        new BigDecimal("25.00"),
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE),
                        Set.of(TradeTerms.Delivery.MEETUP),
                        TradeTerms.Acceptance.SKIPPED);
        var direct =
                orderWith(
                        directTerms,
                        new TradeTerms.Option(
                                Optional.of(TradeTerms.Payment.ONLINE),
                                TradeTerms.Delivery.MEETUP));
        assertNull(direct.acceptanceDeadline());
        assertEquals(MarketOrder.Status.AWAITING_PAYMENT, direct.status());
        assertEquals(T0.plus(Duration.ofMinutes(30)), direct.paymentDeadline());
        assertThrows(
                IllegalStateException.class,
                () -> direct.recordOnlinePayment(T0.plus(Duration.ofMinutes(30))));
        assertTrue(direct.expirePayment(T0.plus(Duration.ofMinutes(30))));
        assertTrue(direct.returnsStockOnClosure());
        assertThrows(IllegalStateException.class, () -> direct.accept(T0.plusSeconds(10)));

        var negotiatedTerms =
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        new BigDecimal("40.00"),
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.REQUIRED,
                        Set.of(),
                        Set.of());
        var negotiated = orderWith(negotiatedTerms, null);
        assertEquals(T0.plus(Duration.ofHours(24)), negotiated.acceptanceDeadline());
        assertNull(negotiated.paymentDeadline());
        negotiated.accept(T0.plusSeconds(60));
        negotiated.accept(T0.plusSeconds(120));
        assertEquals(MarketOrder.Status.NEGOTIATING, negotiated.status());
        assertThrows(IllegalStateException.class, () -> negotiated.reject(T0.plusSeconds(130)));
        assertThrows(
                IllegalStateException.class, () -> negotiated.confirm(1, true, T0.plusSeconds(10)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        negotiated.propose(
                                new TradeTerms.Option(
                                        Optional.of(TradeTerms.Payment.IN_PERSON),
                                        TradeTerms.Delivery.PLATFORM)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        negotiated.propose(
                                new TradeTerms.Option(
                                        Optional.empty(), TradeTerms.Delivery.MEETUP)));

        var platformOnline =
                new TradeTerms.Option(
                        Optional.of(TradeTerms.Payment.ONLINE), TradeTerms.Delivery.PLATFORM);
        negotiated.propose(platformOnline);
        negotiated.confirm(1, true, T0.plusSeconds(200));
        negotiated.confirm(1, false, T0.plusSeconds(210));
        negotiated.confirm(1, false, T0.plusSeconds(220));
        assertEquals(MarketOrder.Status.AWAITING_PAYMENT, negotiated.status());
        negotiated.recordOnlinePayment(T0.plusSeconds(300));
        assertEquals(T0.plusSeconds(300), negotiated.cancellationClosureTime());
        assertFalse(negotiated.hasGoodsWithCourier());

        assertThrows(
                IllegalStateException.class,
                () -> negotiated.recordMeetupHandover(T0.plusSeconds(305)));
        assertThrows(
                IllegalStateException.class, () -> negotiated.handOver(T0.plusSeconds(310)));
        negotiated.pickUp(T0.plusSeconds(320));
        assertTrue(negotiated.hasGoodsWithCourier());
        assertThrows(
                IllegalStateException.class,
                () -> negotiated.recordDeliveryException("Seller ran out", true));
        assertThrows(
                IllegalStateException.class, () -> negotiated.confirmReceipt(T0.plusSeconds(330)));

        negotiated.recordDeliveryException("Courier bike flat", false);
        assertThrows(
                IllegalStateException.class, () -> negotiated.switchToMeetup(false));
        negotiated.switchToMeetup(true);
        assertFalse(negotiated.hasGoodsWithCourier());
        assertEquals(TradeTerms.Delivery.MEETUP, negotiated.deliveryMethod());
        negotiated.recordMeetupHandover(T0.plusSeconds(340));
        negotiated.recordMeetupHandover(T0.plusSeconds(345));
        negotiated.confirmReceipt(T0.plusSeconds(350));
        negotiated.confirmReceipt(T0.plusSeconds(355));
        assertEquals(MarketOrder.Status.COMPLETED, negotiated.status());
        assertFalse(negotiated.returnsStockOnClosure());
    }

    @Test
    void deliveryTaskAndIssueEnforceStateMachineTransitions() {
        var orderId = UUID.randomUUID();
        var task = DeliveryTask.assigned(orderId, 10, 1, T0);
        assertThrows(IllegalStateException.class, () -> task.handOver(T0.plusSeconds(10)));

        var picked = task.pickUp(T0.plusSeconds(10));
        assertSame(picked, picked.pickUp(T0.plusSeconds(20)));
        var handed = picked.handOver(T0.plusSeconds(30));
        assertSame(handed, handed.pickUp(T0.plusSeconds(40)));
        assertSame(handed, handed.handOver(T0.plusSeconds(50)));
        assertThrows(IllegalStateException.class, handed::fail);

        var failed = picked.fail();
        assertEquals(DeliveryTask.Status.FAILED, failed.status());
        assertThrows(IllegalStateException.class, failed::fail);
        assertThrows(IllegalStateException.class, () -> failed.pickUp(T0.plusSeconds(60)));
        var closed = failed.close();
        assertEquals(DeliveryTask.Status.CLOSED, closed.status());
        assertThrows(IllegalStateException.class, closed::fail);

        var notPicked =
                new DeliveryIssue(
                        1L,
                        orderId,
                        2L,
                        "No courier",
                        T0,
                        DeliveryIssue.GoodsState.NOT_PICKED,
                        null,
                        null,
                        null,
                        null,
                        null,
                        DeliveryIssue.Resolution.OPEN,
                        null,
                        null,
                        null);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        notPicked.verifyGoods(
                                DeliveryIssue.GoodsState.RETURNED, 1L, "Note", T0.plusSeconds(10)));
        var buyerAgreed = notPicked.agreeToMeetup(true, T0.plusSeconds(15));
        assertFalse(buyerAgreed.agreed());
        assertEquals(
                T0.plusSeconds(15),
                buyerAgreed.agreeToMeetup(true, T0.plusSeconds(20)).buyerAgreedAt());
        var bothAgreed = buyerAgreed.agreeToMeetup(false, T0.plusSeconds(25));
        assertTrue(bothAgreed.agreed());

        var unverified =
                new DeliveryIssue(
                        2L,
                        orderId,
                        10L,
                        "Package delayed",
                        T0,
                        DeliveryIssue.GoodsState.UNVERIFIED,
                        null,
                        null,
                        null,
                        null,
                        null,
                        DeliveryIssue.Resolution.OPEN,
                        null,
                        null,
                        null);
        assertThrows(
                IllegalStateException.class,
                () -> unverified.agreeToMeetup(true, T0.plusSeconds(5)));
        assertThrows(
                IllegalStateException.class,
                () ->
                        unverified.resolve(
                                DeliveryIssue.Resolution.CANCELLED,
                                1L,
                                "Close",
                                T0.plusSeconds(5)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        unverified.verifyGoods(
                                DeliveryIssue.GoodsState.UNVERIFIED,
                                1L,
                                "Still unknown",
                                T0.plusSeconds(5)));

        var damaged =
                unverified.verifyGoods(
                        DeliveryIssue.GoodsState.DAMAGED, 1L, "Crushed", T0.plusSeconds(30));
        assertThrows(
                IllegalStateException.class, () -> damaged.agreeToMeetup(true, T0.plusSeconds(35)));
        var resolved =
                damaged.resolve(
                        DeliveryIssue.Resolution.CANCELLED, 1L, "Refund buyer", T0.plusSeconds(40));
        assertThrows(
                IllegalStateException.class,
                () ->
                        resolved.resolve(
                                DeliveryIssue.Resolution.CANCELLED,
                                1L,
                                "Again",
                                T0.plusSeconds(45)));
    }

    @Test
    void afterSaleRequestAndReturnEligibilityEnforceWindowsAndTransitions() {
        var claim =
                new AfterSaleRequest.Claim(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        1,
                        new BigDecimal("25.00"),
                        "Damaged corner",
                        T0);
        var open = AfterSaleRequest.submitted(claim);
        assertEquals(T0.plus(Duration.ofHours(48)), open.sellerReplyDeadline());
        assertFalse(open.closed());
        assertThrows(
                IllegalStateException.class,
                () -> open.askForReview(T0.plus(Duration.ofHours(48)).minusSeconds(1)));
        assertThrows(IllegalStateException.class, open::closeRejectedRequest);

        var rejected = open.sellerReply(false);
        assertEquals(AfterSaleRequest.Status.SELLER_REJECTED, rejected.status());
        var closedByBuyer = rejected.closeRejectedRequest();
        assertEquals(AfterSaleRequest.Status.DENIED, closedByBuyer.status());
        assertTrue(closedByBuyer.closed());

        var escalated = open.askForReview(T0.plus(Duration.ofHours(48)));
        var approved = escalated.resolveReview(true);
        var returned = approved.registerReturn();
        var exception = returned.inspect(false);
        var reopened = exception.resolveReturnException(true);
        assertEquals(AfterSaleRequest.Status.AWAITING_INSPECTION, reopened.status());
        var denied = exception.resolveReturnException(false);
        assertEquals(AfterSaleRequest.Status.DENIED, denied.status());

        var refunding = reopened.inspect(true);
        var failed = refunding.refundFailed("SIM_FAIL");
        assertEquals("SIM_FAIL", failed.refundFailure());
        var refunded = failed.refunded(T0.plus(Duration.ofHours(60)));
        assertTrue(refunded.closed());
        assertNull(refunded.refundFailure());
        assertNotNull(refunded.refundedAt());

        var unsupportedSale =
                completedOrder(TradeTerms.Type.SALE, TradeTerms.AfterSale.UNSUPPORTED, 2);
        assertThrows(
                IllegalStateException.class,
                () -> ReturnEligibility.refundAmount(unsupportedSale, 1, 0, T0.plusSeconds(60)));

        var giftOrder = completedOrder(TradeTerms.Type.GIFT, null, 1);
        assertThrows(
                IllegalStateException.class,
                () -> ReturnEligibility.refundAmount(giftOrder, 1, 0, T0.plusSeconds(60)));

        var eligible = completedOrder(TradeTerms.Type.SALE, TradeTerms.AfterSale.SUPPORTED, 3);
        Instant receivedAt = eligible.progress().receivedAt();
        assertEquals(
                new BigDecimal("50.00"),
                ReturnEligibility.refundAmount(
                        eligible, 2, 1, receivedAt.plus(Duration.ofHours(168))));
        assertThrows(
                IllegalStateException.class,
                () -> ReturnEligibility.refundAmount(eligible, 1, 0, receivedAt.minusSeconds(1)));
        assertThrows(
                IllegalStateException.class,
                () ->
                        ReturnEligibility.refundAmount(
                                eligible,
                                1,
                                0,
                                receivedAt.plus(Duration.ofHours(168)).plusSeconds(1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> ReturnEligibility.refundAmount(eligible, 0, 0, receivedAt.plusSeconds(10)));
        assertThrows(
                IllegalArgumentException.class,
                () -> ReturnEligibility.refundAmount(eligible, 2, 2, receivedAt.plusSeconds(10)));
    }

    @Test
    void governanceValueObjectsAndQueryBoundsValidateInputs() {
        var target = new Report.Target(Report.TargetType.PRODUCT, UUID.randomUUID());
        var photo = new ProductImage("img", "image/png", 1200);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new Report.Submission(
                                target,
                                Report.Category.OTHER,
                                "Too many photos",
                                List.of(photo, photo, photo, photo, photo, photo)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Report.Submission(target, Report.Category.OTHER, "   ", List.of()));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new Report.Submission(
                                target, Report.Category.OTHER, "a".repeat(501), List.of()));

        var submission =
                new Report.Submission(
                        target,
                        Report.Category.DESCRIPTION_MISMATCH,
                        "  Mismatch  ",
                        List.of(photo));
        assertEquals("Mismatch", submission.description());

        var badPayments = new HashSet<TradeTerms.Payment>();
        badPayments.add(null);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new TradeTerms(
                                TradeTerms.Type.SALE,
                                BigDecimal.TEN,
                                TradeTerms.AfterSale.SUPPORTED,
                                TradeTerms.Confirmation.SKIPPED,
                                badPayments,
                                Set.of(TradeTerms.Delivery.MEETUP)));
        var report = new Report(UUID.randomUUID(), 2L, submission, T0, null);
        var review =
                new Report.Review(1L, T0.plusSeconds(60), Report.Decision.DISMISS, "No violation");
        var reviewed = report.reviewed(review);
        assertThrows(IllegalStateException.class, () -> reviewed.reviewed(review));

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new AccountRestriction(
                                UUID.randomUUID(), 2L, 1L, T0, T0, "Same instant", null));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new AccountRestriction(
                                UUID.randomUUID(),
                                2L,
                                1L,
                                T0,
                                T0.minusSeconds(1),
                                "Before start",
                                null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new AccountRestriction.Release(1L, T0, " "));

        var stats =
                new TradeStatistics(
                        5,
                        new BigDecimal("125.00"),
                        2,
                        new BigDecimal("50.00"),
                        3);
        assertEquals(3, stats.netSoldQuantity());
        assertEquals(new BigDecimal("75.00"), stats.netSaleAmount());

        assertEquals("reason", CancellationRequest.requiredReason("  reason  "));
        assertEquals("好".repeat(500), CancellationRequest.requiredReason("好".repeat(500)));
        assertThrows(
                IllegalArgumentException.class,
                () -> CancellationRequest.requiredReason("好".repeat(501)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ReviewDecision(ReviewDecision.Outcome.APPROVED, "extra"));
        assertThrows(
                IllegalArgumentException.class,
                () -> ReviewDecision.rejection("   "));

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ProductQuery(
                                null,
                                null,
                                BigDecimal.TEN,
                                BigDecimal.ONE,
                                null,
                                null,
                                20,
                                0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProductQuery(null, null, null, null, null, null, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProductQuery(null, null, null, null, null, null, 101, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProductQuery(null, null, null, null, null, null, 10, -1));
        assertEquals(
                Product.Status.PUBLISHED,
                new ProductQuery(" ", " ", null, null, null, null, 10, 0).status());

        assertThrows(
                IllegalArgumentException.class,
                () -> new AuditQuery(null, T0, T0, null, null, 10, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new AuditQuery(null, T0, T0.minusSeconds(1), null, null, 10, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new AuditQuery(null, null, null, null, null, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new AuditQuery(null, null, null, null, null, 10, -1));
    }

    private static MarketOrder orderWith(TradeTerms terms, TradeTerms.Option selection) {
        var identity =
                new MarketOrder.Identity(
                        UUID.randomUUID(), UUID.randomUUID(), 2L, 3L, UUID.randomUUID(), T0);
        return MarketOrder.reserved(identity, new OrderSnapshot("Item", 1, 1, terms, selection));
    }

    private static MarketOrder completedOrder(
            TradeTerms.Type type, TradeTerms.AfterSale afterSale, int quantity) {
        boolean gift = type == TradeTerms.Type.GIFT;
        var terms =
                new TradeTerms(
                        type,
                        gift ? BigDecimal.ZERO : new BigDecimal("25.00"),
                        afterSale,
                        TradeTerms.Confirmation.SKIPPED,
                        gift ? Set.of() : Set.of(TradeTerms.Payment.IN_PERSON),
                        Set.of(TradeTerms.Delivery.MEETUP),
                        TradeTerms.Acceptance.SKIPPED);
        var option =
                new TradeTerms.Option(
                        gift ? Optional.empty() : Optional.of(TradeTerms.Payment.IN_PERSON),
                        TradeTerms.Delivery.MEETUP);
        var identity =
                new MarketOrder.Identity(
                        UUID.randomUUID(), UUID.randomUUID(), 2L, 3L, UUID.randomUUID(), T0);
        var order =
                MarketOrder.reserved(
                        identity, new OrderSnapshot("Item", 1, quantity, terms, option));
        if (!gift) {
            order.recordOfflinePayment(T0.plusSeconds(10));
        }
        order.recordMeetupHandover(T0.plusSeconds(20));
        order.confirmReceipt(T0.plusSeconds(30));
        return order;
    }
}
