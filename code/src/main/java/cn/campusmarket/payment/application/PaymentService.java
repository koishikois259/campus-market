package cn.campusmarket.payment.application;

import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.order.application.OrderUpdates;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class PaymentService {
    private final OrderUpdates updates;
    private final PaymentStore payments;
    private final PaymentChannel channel;
    private final ReturnFundsChannel returnFunds;
    private final UserAccountStore accounts;
    private final AccessPolicy access;
    private final Clock clock;

    public PaymentService(
            OrderUpdates updates,
            PaymentStore payments,
            PaymentChannel channel,
            ReturnFundsChannel returnFunds,
            UserAccountStore accounts,
            AccessPolicy access,
            Clock clock) {
        this.updates = updates;
        this.payments = payments;
        this.channel = channel;
        this.returnFunds = returnFunds;
        this.accounts = accounts;
        this.access = access;
        this.clock = clock;
    }

    @Audited(value = Action.PAYMENT_STARTED, subject = Subject.ORDER)
    public Optional<PaymentRecord> beginOnline(long buyer, UUID orderId) {
        var order = updates.lock(orderId);
        requireBuyer(buyer, order);
        var before = order.status();
        if (order.expirePayment(clock.instant())) {
            updates.save(order, before);
            return Optional.empty();
        }
        var existing = payments.find(orderId);
        if (order.status() != MarketOrder.Status.CANCELLED
                && existing.filter(payment -> payment.capture() == PaymentRecord.Capture.SUCCEEDED)
                        .isPresent()) {
            return existing;
        }
        if (order.status() != MarketOrder.Status.AWAITING_PAYMENT) {
            throw new IllegalStateException("The order is not awaiting online payment");
        }
        if (existing.isPresent()) {
            return existing;
        }
        payments.begin(orderId, order.snapshot().total());
        return payments.find(orderId);
    }

    /** Only the local simulation calls this method. It is not a callback endpoint. */
    @Audited(value = Action.PAYMENT_SIMULATED, subject = Subject.ORDER, system = true)
    public PaymentRecord applySimulatedResult(UUID orderId, BigDecimal amount, boolean succeeded) {
        var order = updates.lock(orderId);
        var payment =
                payments.find(orderId)
                        .orElseThrow(
                                () -> new IllegalStateException("No prior online payment intent"));
        if (payment.amount().compareTo(amount) != 0) {
            throw new IllegalArgumentException("Payment amount does not match the order");
        }
        if (payment.capture() == PaymentRecord.Capture.SUCCEEDED) {
            return payment;
        }
        var before = order.status();
        var now = clock.instant();
        boolean expired = order.expirePayment(now);
        if (!succeeded
                || channel.execute(orderId, PaymentChannel.Operation.CAPTURE, amount)
                        == PaymentChannel.Result.FAILED) {
            payments.capture(orderId, PaymentRecord.Capture.FAILED, null);
            if (expired) {
                updates.save(order, before);
            }
            return payments.find(orderId).orElseThrow();
        }
        if (order.status() == MarketOrder.Status.CANCELLED) {
            payments.capture(orderId, PaymentRecord.Capture.SUCCEEDED, now);
            payments.requestRefund(orderId, "Payment arrived after cancellation");
        } else {
            order.recordOnlinePayment(now);
            payments.capture(orderId, PaymentRecord.Capture.SUCCEEDED, now);
        }
        updates.save(order, before);
        return payments.find(orderId).orElseThrow();
    }

    @Audited(value = Action.PAYMENT_OFFLINE_CONFIRMED, subject = Subject.ORDER)
    public MarketOrder confirmOffline(long seller, UUID orderId) {
        var order = updates.lock(orderId);
        if (!access.canManageProduct(accounts.findById(seller), order.identity().sellerId())) {
            throw new SecurityException("Only the seller may confirm offline payment");
        }
        var before = order.status();
        order.recordOfflinePayment(clock.instant());
        updates.save(order, before);
        return order;
    }

    @Audited(value = Action.FUNDS_PROCESSED, subject = Subject.ORDER, system = true)
    public Optional<PaymentRecord> processPending(UUID orderId) {
        return process(updates.lock(orderId), false);
    }

    @Audited(value = Action.FUNDS_RETRIED, subject = Subject.ORDER)
    public Optional<PaymentRecord> retry(long admin, UUID orderId) {
        requireAdmin(admin);
        return process(updates.lock(orderId), true);
    }

    @Transactional(readOnly = true)
    public List<PaymentRecord> failedWork(long admin, int limit, int offset) {
        requireAdmin(admin);
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid page");
        }
        return payments.failedWork(limit, offset).stream()
                .map(payments::find)
                .flatMap(Optional::stream)
                .toList();
    }

    private void requireAdmin(long admin) {
        if (!access.canAdminister(accounts.findById(admin))) {
            throw new SecurityException("Administrator role is required for funds operations");
        }
    }

    private Optional<PaymentRecord> process(MarketOrder order, boolean retryFailed) {
        UUID id = order.identity().id();
        var record = payments.find(id);
        if (record.isEmpty() || record.get().capture() != PaymentRecord.Capture.SUCCEEDED) {
            return record;
        }
        var payment = record.get();
        if (shouldRefund(order, payment, retryFailed)) {
            finish(payment, PaymentChannel.Operation.REFUND, payment.amount());
        } else if (shouldSettle(order, payment, retryFailed)) {
            settleRemaining(payment);
        }
        return payments.find(id);
    }

    private static boolean shouldRefund(
            MarketOrder order, PaymentRecord payment, boolean retryFailed) {
        return order.status() == MarketOrder.Status.CANCELLED
                && (payment.refund() == PaymentRecord.Work.PENDING
                        || (retryFailed && payment.refund() == PaymentRecord.Work.FAILED));
    }

    private static boolean shouldSettle(
            MarketOrder order, PaymentRecord payment, boolean retryFailed) {
        return order.status() == MarketOrder.Status.COMPLETED
                && payment.refund() == PaymentRecord.Work.NONE
                && (payment.settlement() == PaymentRecord.Work.NONE
                        || (retryFailed && payment.settlement() == PaymentRecord.Work.FAILED));
    }

    private void settleRemaining(PaymentRecord payment) {
        UUID id = payment.orderId();
        var remaining = payment.amount().subtract(returnFunds.totalRefunded(id));
        if (remaining.signum() == 0) {
            payments.finish(id, PaymentChannel.Operation.SETTLE, PaymentChannel.Result.SUCCEEDED);
            return;
        }
        finish(payment, PaymentChannel.Operation.SETTLE, remaining);
    }

    private void finish(
            PaymentRecord payment, PaymentChannel.Operation operation, BigDecimal amount) {
        var result = channel.execute(payment.orderId(), operation, amount);
        payments.finish(payment.orderId(), operation, result);
    }

    private void requireBuyer(long actor, MarketOrder order) {
        var identity = order.identity();
        if (actor != identity.buyerId()
                || !access.canReadOrder(
                        accounts.findById(actor), identity.buyerId(), identity.sellerId())
                || order.paymentMethod() != TradeTerms.Payment.ONLINE) {
            throw new SecurityException("Only the buyer of an online sale may pay");
        }
    }
}
