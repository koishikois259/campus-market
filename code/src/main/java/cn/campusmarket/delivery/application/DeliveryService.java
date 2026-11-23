package cn.campusmarket.delivery.application;

import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.delivery.domain.DeliveryIssue;
import cn.campusmarket.delivery.domain.DeliveryTask;
import cn.campusmarket.order.application.OrderStore;
import cn.campusmarket.order.application.OrderUpdates;
import cn.campusmarket.order.domain.CancellationRequest;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.payment.application.PaymentStore;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import cn.campusmarket.user.domain.UserRole;
import java.time.Clock;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class DeliveryService {
    private final DeliveryStore deliveries;
    private final OrderUpdates updates;
    private final OrderStore orders;
    private final PaymentStore payments;
    private final UserAccountStore accounts;
    private final AccessPolicy access;
    private final Clock clock;

    public DeliveryService(
            DeliveryStore deliveries,
            OrderUpdates updates,
            OrderStore orders,
            PaymentStore payments,
            UserAccountStore accounts,
            AccessPolicy access,
            Clock clock) {
        this.deliveries = deliveries;
        this.updates = updates;
        this.orders = orders;
        this.payments = payments;
        this.accounts = accounts;
        this.access = access;
        this.clock = clock;
    }

    @Audited(value = Action.DELIVERY_ASSIGNED, subject = Subject.ORDER)
    public DeliveryTask assign(long admin, UUID id, long courier) {
        requireAdmin(admin);
        var order = updates.lock(id);
        if (!access.canHandleDeliveryTask(accounts.findById(courier), courier)) {
            throw new IllegalArgumentException("Assignee must have the delivery role");
        }
        order.requirePlatformDelivery();
        var existing = deliveries.task(id);
        if (existing.isPresent()) {
            var task = existing.get();
            if (task.assignee() == courier) {
                return task;
            }
            throw new IllegalStateException("The order already has an assigned task");
        }
        var task = DeliveryTask.assigned(id, courier, admin, clock.instant());
        deliveries.insertTask(task);
        return task;
    }

    @Audited(value = Action.DELIVERY_PICKED_UP, subject = Subject.ORDER)
    public DeliveryTask pickUp(long actor, UUID id) {
        var order = updates.lock(id);
        var task = taskFor(actor, id);
        var changed = task.pickUp(clock.instant());
        if (changed != task) {
            order.pickUp(changed.pickedAt());
            deliveries.saveTask(changed);
            updates.save(order, order.status());
        }
        return changed;
    }

    @Audited(value = Action.DELIVERY_HANDED_OVER, subject = Subject.ORDER)
    public DeliveryTask handOver(long actor, UUID id) {
        var order = updates.lock(id);
        var task = taskFor(actor, id);
        var changed = task.handOver(clock.instant());
        if (changed != task) {
            order.handOver(changed.handedAt());
            deliveries.saveTask(changed);
            updates.save(order, order.status());
        }
        return changed;
    }

    @Audited(value = Action.DELIVERY_ISSUE_REPORTED, subject = Subject.ORDER, reason = 2)
    public DeliveryIssue reportTaskFailure(long courier, UUID id, String reason) {
        var order = updates.lock(id);
        var task = taskFor(courier, id);
        if (task.status() == DeliveryTask.Status.FAILED) {
            return latestIssue(id);
        }
        deliveries.saveTask(task.fail());
        return report(order, courier, reason, false);
    }

    @Audited(value = Action.DELIVERY_ISSUE_REPORTED, subject = Subject.ORDER, reason = 2)
    public DeliveryIssue reportNoCourier(long admin, UUID id, String reason) {
        requireAdmin(admin);
        var order = updates.lock(id);
        order.requirePlatformDelivery();
        if (deliveries.task(id).isPresent()) {
            throw new IllegalStateException("This order already has an assigned courier");
        }
        return report(order, admin, reason, false);
    }

    @Audited(value = Action.DELIVERY_ISSUE_REPORTED, subject = Subject.ORDER, reason = 2)
    public DeliveryIssue reportCannotDeliver(long seller, UUID id, String reason) {
        var order = updates.lock(id);
        if (!access.canManageProduct(accounts.findById(seller), order.identity().sellerId())) {
            throw new SecurityException("Only the order seller may report inability to deliver");
        }
        deliveries
                .task(id)
                .filter(task -> task.status() != DeliveryTask.Status.CLOSED)
                .ifPresent(task -> deliveries.saveTask(task.fail()));
        return report(order, seller, reason, true);
    }

    @Audited(value = Action.DELIVERY_GOODS_CHECKED, subject = Subject.ORDER, reason = 4)
    public DeliveryIssue verifyGoods(
            long admin, UUID id, long issueId, DeliveryIssue.GoodsState state, String note) {
        requireAdmin(admin);
        updates.lock(id);
        var issue =
                requireIssue(id, issueId)
                        .verifyGoods(
                                state,
                                admin,
                                CancellationRequest.requiredReason(note),
                                clock.instant());
        deliveries.saveIssue(issue);
        return issue;
    }

    @Audited(value = Action.DELIVERY_SWITCH_APPROVED, subject = Subject.ORDER)
    public DeliveryIssue agreeToMeetup(long actor, UUID id, long issueId) {
        var order = updates.lock(id);
        requireParticipant(actor, order);
        var issue = requireIssue(id, issueId);
        if (issue.resolution() == DeliveryIssue.Resolution.MEETUP) {
            return issue;
        }
        var now = clock.instant();
        issue = issue.agreeToMeetup(actor == order.identity().buyerId(), now);
        if (issue.agreed()) {
            order.switchToMeetup(issue.goods() == DeliveryIssue.GoodsState.RETURNED);
            issue = issue.resolve(DeliveryIssue.Resolution.MEETUP, actor, null, now);
            closeTask(id);
            updates.save(order, order.status());
        }
        deliveries.saveIssue(issue);
        return issue;
    }

    @Audited(value = Action.DELIVERY_CANCELLATION_REVIEWED, subject = Subject.ORDER, reason = 3)
    public DeliveryIssue cancelAfterReview(long admin, UUID id, long issueId, String note) {
        requireAdmin(admin);
        var order = updates.lock(id);
        var issue = requireIssue(id, issueId);
        if (issue.resolution() == DeliveryIssue.Resolution.CANCELLED) {
            return issue;
        }
        var now = clock.instant();
        var resolved =
                issue.resolve(
                        DeliveryIssue.Resolution.CANCELLED,
                        admin,
                        CancellationRequest.requiredReason(note),
                        now);
        final var before = order.status();
        order.cancelAfterDeliveryException(
                now, issue.goods() != DeliveryIssue.GoodsState.UNVERIFIED);
        payments.find(id)
                .filter(payment -> payment.capture() == PaymentRecord.Capture.SUCCEEDED)
                .ifPresent(payment -> payments.requestRefund(id, issue.reason()));
        deliveries.saveIssue(resolved);
        updates.save(order, before);
        return resolved;
    }

    @Transactional(readOnly = true)
    public DeliveryTask findTask(long courier, UUID id) {
        return taskFor(courier, id);
    }

    @Transactional(readOnly = true)
    public List<DeliveryTask> assignedTo(long courier, int limit, int offset) {
        if (!accounts.findById(courier)
                .map(user -> user.hasRole(UserRole.DELIVERY_AGENT))
                .orElse(false)) {
            throw new SecurityException("Delivery role is required");
        }
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid page");
        }
        return deliveries.assignedTo(courier, limit, offset);
    }

    @Transactional(readOnly = true)
    public DeliveryIssue findIssue(long actor, UUID id) {
        if (!access.canAdminister(accounts.findById(actor))) {
            var order =
                    orders.find(id)
                            .orElseThrow(() -> new NoSuchElementException("Order not found"));
            requireParticipant(actor, order);
        }
        return latestIssue(id);
    }

    private DeliveryIssue report(
            MarketOrder order, long actor, String reason, boolean sellerCannotSupplyGoods) {
        String description = CancellationRequest.requiredReason(reason);
        order.recordDeliveryException(description, sellerCannotSupplyGoods);
        UUID id = order.identity().id();
        var state =
                order.hasGoodsWithCourier()
                        ? DeliveryIssue.GoodsState.UNVERIFIED
                        : DeliveryIssue.GoodsState.NOT_PICKED;
        deliveries.report(id, actor, description, state, clock.instant());
        updates.save(order, order.status());
        return latestIssue(id);
    }

    private DeliveryTask taskFor(long actor, UUID id) {
        var task =
                deliveries
                        .task(id)
                        .orElseThrow(() -> new NoSuchElementException("No delivery task"));
        if (!access.canHandleDeliveryTask(accounts.findById(actor), task.assignee())) {
            throw new SecurityException("Only the assigned courier may access this task");
        }
        return task;
    }

    private DeliveryIssue latestIssue(UUID id) {
        return deliveries.latestIssue(id).orElseThrow(() -> new NoSuchElementException("No issue"));
    }

    private DeliveryIssue requireIssue(UUID order, long issueId) {
        var issue = latestIssue(order);
        if (issue.id() != issueId) {
            throw new IllegalStateException("Delivery issue has changed");
        }
        return issue;
    }

    private void closeTask(UUID id) {
        deliveries.task(id).ifPresent(task -> deliveries.saveTask(task.close()));
    }

    @EventListener
    public void closeCancelledTask(OrderUpdates.Cancelled cancelled) {
        UUID id = cancelled.orderId();
        closeTask(id);
        deliveries
                .latestIssue(id)
                .filter(issue -> issue.resolution() == DeliveryIssue.Resolution.OPEN)
                .ifPresent(
                        issue ->
                                deliveries.saveIssue(
                                        issue.resolve(
                                                DeliveryIssue.Resolution.CANCELLED,
                                                null,
                                                null,
                                                clock.instant())));
    }

    private void requireAdmin(long actor) {
        if (!access.canAdminister(accounts.findById(actor))) {
            throw new SecurityException("Administrator role is required");
        }
    }

    private void requireParticipant(long actor, MarketOrder order) {
        var id = order.identity();
        if (!access.canReadOrder(accounts.findById(actor), id.buyerId(), id.sellerId())) {
            throw new SecurityException("Only order participants may access this issue");
        }
    }
}
