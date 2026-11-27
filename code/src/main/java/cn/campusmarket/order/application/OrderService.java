package cn.campusmarket.order.application;

import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.order.domain.CancellationRequest;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class OrderService {
    private final OrderStore orders;
    private final OrderUpdates updates;
    private final CancellationStore cancellations;
    private final UserAccountStore accounts;
    private final AccessPolicy access;
    private final Clock clock;

    public OrderService(
            OrderStore orders,
            OrderUpdates updates,
            CancellationStore cancellations,
            UserAccountStore accounts,
            AccessPolicy access,
            Clock clock) {
        this.orders = orders;
        this.updates = updates;
        this.cancellations = cancellations;
        this.accounts = accounts;
        this.access = access;
        this.clock = clock;
    }

    @Audited(value = Action.ORDER_ACCEPTED, subject = Subject.ORDER)
    public MarketOrder accept(long sellerId, UUID id) {
        var order = updates.lock(id);
        requireSeller(sellerId, order);
        var before = order.status();
        order.accept(clock.instant());
        updates.save(order, before);
        return order;
    }

    @Audited(value = Action.ORDER_REJECTED, subject = Subject.ORDER)
    public MarketOrder reject(long sellerId, UUID id) {
        var order = updates.lock(id);
        requireSeller(sellerId, order);
        var before = order.status();
        order.reject(clock.instant());
        updates.save(order, before);
        return order;
    }

    @Audited(value = Action.PLAN_PROPOSED, subject = Subject.ORDER)
    public MarketOrder propose(long actor, UUID id, TradeTerms.Option option) {
        var order = updates.lock(id);
        requireParticipant(actor, order);
        order.propose(option);
        updates.save(order, order.status());
        return order;
    }

    @Audited(value = Action.PLAN_CONFIRMED, subject = Subject.ORDER)
    public MarketOrder confirm(long actor, UUID id, long version) {
        var order = updates.lock(id);
        requireParticipant(actor, order);
        var before = order.status();
        order.confirm(version, actor == order.identity().buyerId(), clock.instant());
        updates.save(order, before);
        return order;
    }

    @Audited(value = Action.CANCELLATION_REQUESTED, subject = Subject.ORDER, reason = 2)
    public MarketOrder requestCancellation(long actor, UUID id, String reason) {
        var order = updates.lock(id);
        requireParticipant(actor, order);
        var before = order.status();
        Instant now = clock.instant();
        if (order.expire(now)) {
            updates.save(order, before);
            return order;
        }
        String message = CancellationRequest.requiredReason(reason);
        var previous = cancellations.latest(id);
        if (order.isGift()
                && order.status() == MarketOrder.Status.CANCELLED
                && previous.filter(
                                request ->
                                        request.decision() == CancellationRequest.Decision.APPROVED
                                                && request.requester() == actor
                                                && request.reason().equals(message))
                        .isPresent()) {
            return order;
        }
        order.requireOrdinaryCancellation();
        if (order.isGift()) {
            cancellations.insert(id, actor, message, now);
            var request = cancellations.latest(id).orElseThrow();
            cancellations.answer(request.id(), null, CancellationRequest.Decision.APPROVED, now);
            order.cancelByAgreement(now, message);
            updates.save(order, before);
            return order;
        }
        if (previous.isPresent()
                && previous.get().decision() == CancellationRequest.Decision.PENDING) {
            if (previous.get().requester() != actor) {
                throw new IllegalStateException("Answer the existing cancellation request");
            }
        } else {
            cancellations.insert(id, actor, message, now);
        }
        return order;
    }

    @Audited(value = Action.CANCELLATION_ANSWERED, subject = Subject.ORDER)
    public MarketOrder answerCancellation(long actor, UUID id, long requestId, boolean agree) {
        var order = updates.lock(id);
        requireParticipant(actor, order);
        var request =
                cancellations
                        .latest(id)
                        .filter(candidate -> candidate.id() == requestId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Cancellation request has changed"));
        if (actor == request.requester()) {
            throw new SecurityException("Only the other participant may answer");
        }
        if (request.decision() != CancellationRequest.Decision.PENDING) {
            var expected =
                    agree
                            ? CancellationRequest.Decision.APPROVED
                            : CancellationRequest.Decision.REJECTED;
            if (request.decision() == expected) {
                return order;
            }
            throw new IllegalStateException("Cancellation request is already closed");
        }
        var before = order.status();
        Instant now = clock.instant();
        if (!order.expire(now)) {
            order.requireOrdinaryCancellation();
            cancellations.answer(
                    requestId,
                    actor,
                    agree
                            ? CancellationRequest.Decision.APPROVED
                            : CancellationRequest.Decision.REJECTED,
                    now);
            if (agree) {
                order.cancelByAgreement(now, request.reason());
            }
        }
        updates.save(order, before);
        return order;
    }

    @Audited(value = Action.RECEIPT_CONFIRMED, subject = Subject.ORDER)
    public MarketOrder confirmReceipt(long buyer, UUID id) {
        var order = updates.lock(id);
        requireParticipant(buyer, order);
        if (buyer != order.identity().buyerId()) {
            throw new SecurityException("Only the buyer may confirm receipt");
        }
        var before = order.status();
        order.confirmReceipt(clock.instant());
        updates.save(order, before);
        return order;
    }

    @Audited(value = Action.MEETUP_HANDOVER_RECORDED, subject = Subject.ORDER)
    public MarketOrder recordMeetupHandover(long seller, UUID id) {
        var order = updates.lock(id);
        requireSeller(seller, order);
        var before = order.status();
        order.recordMeetupHandover(clock.instant());
        updates.save(order, before);
        return order;
    }

    @Audited(value = Action.ORDER_EXPIRED, subject = Subject.ORDER, system = true)
    public boolean expire(UUID id) {
        var order = updates.lock(id);
        var before = order.status();
        if (!order.expire(clock.instant())) {
            return false;
        }
        updates.save(order, before);
        return true;
    }

    @Transactional(readOnly = true)
    public MarketOrder find(long actor, UUID id) {
        var order =
                orders.find(id)
                        .orElseThrow(() -> new NoSuchElementException("Order does not exist"));
        requireParticipant(actor, order);
        return order;
    }

    @Transactional(readOnly = true)
    public Optional<CancellationRequest> cancellation(long actor, UUID id) {
        find(actor, id);
        return cancellations.latest(id);
    }

    @Transactional(readOnly = true)
    public List<MarketOrder> history(long actor, int limit, int offset) {
        if (accounts.findById(actor).isEmpty()) {
            throw new SecurityException("A verified account is required");
        }
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid page");
        }
        return orders.history(actor, limit, offset);
    }

    private void requireSeller(long actor, MarketOrder order) {
        if (!access.canManageProduct(accounts.findById(actor), order.identity().sellerId())) {
            throw new SecurityException("Only the seller may answer the reservation");
        }
    }

    private void requireParticipant(long actor, MarketOrder order) {
        var id = order.identity();
        if (!access.canReadOrder(accounts.findById(actor), id.buyerId(), id.sellerId())) {
            throw new SecurityException("Only order participants may access this order");
        }
    }
}
