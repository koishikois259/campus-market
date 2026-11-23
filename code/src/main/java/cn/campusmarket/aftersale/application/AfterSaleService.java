package cn.campusmarket.aftersale.application;

import cn.campusmarket.aftersale.application.AfterSaleStore.Action;
import cn.campusmarket.aftersale.application.AfterSaleStore.Activity;
import cn.campusmarket.aftersale.domain.AfterSaleRequest;
import cn.campusmarket.aftersale.domain.AfterSaleRequest.Status;
import cn.campusmarket.aftersale.domain.ReturnEligibility;
import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.order.application.OrderStore;
import cn.campusmarket.order.application.OrderUpdates;
import cn.campusmarket.order.domain.CancellationRequest;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.payment.application.AfterSaleRefunds;
import cn.campusmarket.payment.application.PaymentChannel;
import cn.campusmarket.product.application.ProductService;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import java.time.Clock;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** After-sale use cases share the order lock but keep their lifecycle separate from the order. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class AfterSaleService {
    private final OrderUpdates updates;
    private final OrderStore orders;
    private final AfterSaleStore store;
    private final AfterSaleRefunds refunds;
    private final ProductService products;
    private final UserAccountStore accounts;
    private final AccessPolicy access;
    private final Clock clock;

    public AfterSaleService(
            OrderUpdates updates,
            OrderStore orders,
            AfterSaleStore store,
            AfterSaleRefunds refunds,
            ProductService products,
            UserAccountStore accounts,
            AccessPolicy access,
            Clock clock) {
        this.updates = updates;
        this.orders = orders;
        this.store = store;
        this.refunds = refunds;
        this.products = products;
        this.accounts = accounts;
        this.access = access;
        this.clock = clock;
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_SUBMITTED,
            subject = Subject.AFTER_SALE,
            reason = 4)
    public AfterSaleRequest submit(
            long buyer, UUID orderId, UUID submissionId, int quantity, String reason) {
        Objects.requireNonNull(submissionId, "Submission ID is required");
        var order = updates.lock(orderId);
        requireBuyer(buyer, order);
        String note = CancellationRequest.requiredReason(reason);
        var previous = store.findSubmission(orderId, submissionId);
        if (previous.isPresent()) {
            var claim = previous.get().claim();
            if (claim.quantity() != quantity || !claim.reason().equals(note)) {
                throw new IllegalArgumentException(
                        "Submission ID already belongs to a different request");
            }
            return previous.get();
        }
        var now = clock.instant();
        var amount =
                ReturnEligibility.refundAmount(
                        order, quantity, store.reservedQuantity(orderId), now);
        var claim =
                new AfterSaleRequest.Claim(
                        UUID.randomUUID(), orderId, submissionId, quantity, amount, note, now);
        var request = AfterSaleRequest.submitted(claim);
        store.insert(request);
        store.append(claim.id(), new Activity(buyer, Action.SUBMITTED, note, now));
        return request;
    }

    public void addEvidence(long actor, UUID orderId, UUID requestId, String note) {
        var order = updates.lock(orderId);
        requireParticipant(actor, order);
        var request = load(orderId, requestId);
        if (request.closed()) {
            throw new IllegalStateException("The return request is closed");
        }
        append(request, actor, Action.COMMENTED, CancellationRequest.requiredReason(note));
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_SELLER_REPLIED,
            subject = Subject.AFTER_SALE,
            reason = 4)
    public AfterSaleRequest reply(
            long seller, UUID orderId, UUID requestId, boolean approve, String reason) {
        requireSeller(seller, updates.lock(orderId));
        String note = CancellationRequest.requiredReason(reason);
        return save(
                load(orderId, requestId).sellerReply(approve),
                seller,
                approve ? Action.SELLER_APPROVED : Action.SELLER_REJECTED,
                note);
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_ESCALATED,
            subject = Subject.AFTER_SALE,
            reason = 3)
    public AfterSaleRequest escalate(long buyer, UUID orderId, UUID requestId, String reason) {
        requireBuyer(buyer, updates.lock(orderId));
        return save(
                load(orderId, requestId).askForReview(clock.instant()),
                buyer,
                Action.ESCALATED,
                CancellationRequest.requiredReason(reason));
    }

    public AfterSaleRequest closeRejected(long buyer, UUID orderId, UUID requestId) {
        requireBuyer(buyer, updates.lock(orderId));
        return save(
                load(orderId, requestId).closeRejectedRequest(),
                buyer,
                Action.CLOSED_BY_BUYER,
                null);
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_REVIEWED,
            subject = Subject.AFTER_SALE,
            reason = 4)
    public AfterSaleRequest decide(
            long admin, UUID orderId, UUID requestId, boolean approve, String reason) {
        requireAdmin(admin);
        updates.lock(orderId);
        return save(
                load(orderId, requestId).resolveReview(approve),
                admin,
                approve ? Action.REVIEW_APPROVED : Action.REVIEW_DENIED,
                CancellationRequest.requiredReason(reason));
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_RETURN_RECORDED,
            subject = Subject.AFTER_SALE,
            reason = 3)
    public AfterSaleRequest recordReturn(long buyer, UUID orderId, UUID requestId, String details) {
        requireBuyer(buyer, updates.lock(orderId));
        return save(
                load(orderId, requestId).registerReturn(),
                buyer,
                Action.RETURN_RECORDED,
                CancellationRequest.requiredReason(details));
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_INSPECTED,
            subject = Subject.AFTER_SALE,
            reason = 4)
    public AfterSaleRequest inspect(
            long seller, UUID orderId, UUID requestId, boolean accepted, String details) {
        requireSeller(seller, updates.lock(orderId));
        return save(
                load(orderId, requestId).inspect(accepted),
                seller,
                accepted ? Action.INSPECTION_PASSED : Action.INSPECTION_EXCEPTION,
                CancellationRequest.requiredReason(details));
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_INSPECTION_REVIEWED,
            subject = Subject.AFTER_SALE,
            reason = 4)
    public AfterSaleRequest resolveInspectionException(
            long admin, UUID orderId, UUID requestId, boolean reopenInspection, String decision) {
        requireAdmin(admin);
        updates.lock(orderId);
        return save(
                load(orderId, requestId).resolveReturnException(reopenInspection),
                admin,
                reopenInspection ? Action.INSPECTION_REOPENED : Action.RETURN_DENIED,
                CancellationRequest.requiredReason(decision));
    }

    @Audited(value = OperationLog.Action.AFTER_SALE_REFUNDED_OFFLINE, subject = Subject.AFTER_SALE)
    public AfterSaleRequest confirmOfflineRefund(long buyer, UUID orderId, UUID requestId) {
        var order = updates.lock(orderId);
        requireBuyer(buyer, order);
        if (order.status() != MarketOrder.Status.COMPLETED
                || order.paymentMethod() != TradeTerms.Payment.IN_PERSON) {
            throw new IllegalStateException("A completed offline sale is required");
        }
        var request = load(orderId, requestId);
        if (request.status() == Status.REFUNDED) {
            return request;
        }
        return save(request.refunded(clock.instant()), buyer, Action.REFUNDED_OFFLINE, null);
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_SELLER_FUNDS_CONFIRMED,
            subject = Subject.AFTER_SALE)
    public AfterSaleRequest confirmSimulatedSellerFunds(long seller, UUID orderId, UUID requestId) {
        var order = updates.lock(orderId);
        requireSeller(seller, order);
        var request = load(orderId, requestId);
        if (refunds.sellerReturnRecorded(orderId, requestId)) {
            return request;
        }
        requireRefunding(request);
        var result = refunds.recordSellerReturn(order, requestId, request.claim().amount());
        if (result == PaymentChannel.Result.FAILED) {
            return save(
                    request.refundFailed("SELLER_RETURN_FAILED"),
                    seller,
                    Action.REFUND_FAILED,
                    "Simulated seller return failed");
        }
        return save(request.sellerFundsReturned(), seller, Action.SELLER_RETURN_CONFIRMED, null);
    }

    /** Internal worker entry point for the simulation. Can be invoked explicitly without HTTP. */
    @Audited(
            value = OperationLog.Action.AFTER_SALE_REFUNDED_SIMULATED,
            subject = Subject.AFTER_SALE,
            system = true)
    public AfterSaleRequest processSimulatedRefund(UUID orderId, UUID requestId) {
        return processRefund(updates.lock(orderId), requestId, null);
    }

    @Audited(value = OperationLog.Action.AFTER_SALE_REFUND_RETRIED, subject = Subject.AFTER_SALE)
    public AfterSaleRequest retrySimulatedRefund(long admin, UUID orderId, UUID requestId) {
        requireAdmin(admin);
        return processRefund(updates.lock(orderId), requestId, admin);
    }

    private AfterSaleRequest processRefund(MarketOrder order, UUID requestId, Long actor) {
        var request = load(order.identity().id(), requestId);
        if (order.paymentMethod() != TradeTerms.Payment.ONLINE) {
            throw new IllegalStateException("Offline refunds require buyer confirmation");
        }
        if (request.status() == Status.REFUNDED) {
            return request;
        }
        requireRefunding(request);
        if (actor == null && request.refundFailure() != null) {
            return request;
        }
        return switch (refunds.refund(order, requestId, request.claim().amount())) {
            case AWAITING_SELLER_FUNDS -> request;
            case FAILED ->
                    save(
                            request.refundFailed("ONLINE_REFUND_FAILED"),
                            actor,
                            Action.REFUND_FAILED,
                            "Simulated refund failed");
            case SUCCEEDED ->
                    save(request.refunded(clock.instant()), actor, Action.REFUNDED_ONLINE, null);
        };
    }

    /**
     * Creates one new draft with the returned quantity. The ordinary product review still applies.
     */
    public UUID prepareRelistDraft(long seller, UUID orderId, UUID requestId) {
        var order = updates.lock(orderId);
        requireSeller(seller, order);
        var request = load(orderId, requestId);
        if (request.status() != Status.REFUNDED) {
            throw new IllegalStateException("The return and refund must be completed first");
        }
        var previous = store.relistDraft(requestId);
        if (previous.isPresent()) {
            return previous.get();
        }
        var snapshot = order.snapshot();
        var details =
                new ProductDetails(
                        snapshot.title(),
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        request.claim().quantity(),
                        snapshot.terms());
        var draft = products.createReturnedDraft(seller, details);
        store.linkRelistDraft(requestId, draft.id());
        append(request, seller, Action.RELIST_DRAFT_CREATED, draft.id().toString());
        return draft.id();
    }

    @Transactional(readOnly = true)
    public List<AfterSaleRequest> forOrder(long actor, UUID orderId) {
        requireReader(actor, orderId);
        return store.forOrder(orderId);
    }

    @Transactional(readOnly = true)
    public List<Activity> history(long actor, UUID orderId, UUID requestId) {
        requireReader(actor, orderId);
        load(orderId, requestId);
        return store.history(requestId);
    }

    @Audited(
            value = OperationLog.Action.AFTER_SALE_OVERDUE_REMINDER,
            subject = Subject.AFTER_SALE,
            system = true)
    public boolean remindOverdueReply(UUID orderId, UUID requestId) {
        updates.lock(orderId);
        var request = load(orderId, requestId);
        var now = clock.instant();
        return request.status() == Status.AWAITING_SELLER
                && !now.isBefore(request.sellerReplyDeadline())
                && store.markReplyReminded(requestId, now);
    }

    @Transactional(readOnly = true)
    public List<AfterSaleRequest> overdueSellerReplies(long admin, int limit, int offset) {
        requireAdmin(admin);
        requirePage(limit, offset);
        return store.overdueSellerReplies(clock.instant(), limit, offset);
    }

    @Transactional(readOnly = true)
    public List<AfterSaleRequest> failedRefunds(long admin, int limit, int offset) {
        requireAdmin(admin);
        requirePage(limit, offset);
        return store.failedRefunds(limit, offset);
    }

    private static void requirePage(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid page");
        }
    }

    private AfterSaleRequest load(UUID orderId, UUID requestId) {
        return store.find(orderId, requestId)
                .orElseThrow(() -> new NoSuchElementException("After-sale request does not exist"));
    }

    private AfterSaleRequest save(
            AfterSaleRequest request, Long actor, Action action, String note) {
        store.save(request);
        append(request, actor, action, note);
        return request;
    }

    private void append(AfterSaleRequest request, Long actor, Action action, String note) {
        store.append(request.claim().id(), new Activity(actor, action, note, clock.instant()));
    }

    private void requireReader(long actor, UUID orderId) {
        var order =
                orders.find(orderId)
                        .orElseThrow(() -> new NoSuchElementException("Order not found"));
        if (!access.canAdminister(accounts.findById(actor))) {
            requireParticipant(actor, order);
        }
    }

    private void requireParticipant(long actor, MarketOrder order) {
        var id = order.identity();
        if (!access.canReadOrder(accounts.findById(actor), id.buyerId(), id.sellerId())) {
            throw new SecurityException("Only order participants may act on this return");
        }
    }

    private void requireBuyer(long actor, MarketOrder order) {
        requireParticipant(actor, order);
        if (actor != order.identity().buyerId()) {
            throw new SecurityException("Only the order buyer may perform this action");
        }
    }

    private void requireSeller(long actor, MarketOrder order) {
        if (!access.canManageProduct(accounts.findById(actor), order.identity().sellerId())) {
            throw new SecurityException("Only the order seller may perform this action");
        }
    }

    private void requireAdmin(long actor) {
        if (!access.canAdminister(accounts.findById(actor))) {
            throw new SecurityException("Administrator role is required");
        }
    }

    private static void requireRefunding(AfterSaleRequest request) {
        if (request.status() != Status.REFUNDING) {
            throw new IllegalStateException("An accepted inspection is required before refunding");
        }
    }
}
