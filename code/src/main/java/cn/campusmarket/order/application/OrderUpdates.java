package cn.campusmarket.order.application;

import cn.campusmarket.order.domain.CancellationRequest;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.product.application.ProductStore;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Shared order write boundary. Always lock the order before changing its existing hold. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class OrderUpdates {
    public record Cancelled(UUID orderId) {}

    private final OrderStore orders;
    private final ProductStore products;
    private final CancellationStore cancellations;
    private final ApplicationEventPublisher events;

    public OrderUpdates(
            OrderStore orders,
            ProductStore products,
            CancellationStore cancellations,
            ApplicationEventPublisher events) {
        this.orders = orders;
        this.products = products;
        this.cancellations = cancellations;
        this.events = events;
    }

    public MarketOrder lock(UUID id) {
        return orders.lock(id)
                .orElseThrow(() -> new NoSuchElementException("Order does not exist"));
    }

    public void save(MarketOrder order, MarketOrder.Status before) {
        if (order.status() != before && order.terminal()) {
            releaseInventoryHold(order);
        }
        closePendingCancellation(order);
        orders.save(order);
        if (before != MarketOrder.Status.CANCELLED
                && order.status() == MarketOrder.Status.CANCELLED) {
            events.publishEvent(new Cancelled(order.identity().id()));
        }
    }

    private void releaseInventoryHold(MarketOrder order) {
        var product = products.findForUpdate(order.identity().productId()).orElseThrow();
        product.closeTrade(order.snapshot().quantity(), order.returnsStockOnClosure());
        products.update(product, product.version());
    }

    private void closePendingCancellation(MarketOrder order) {
        Instant closedAt = order.cancellationClosureTime();
        if (closedAt == null) {
            return;
        }
        cancellations
                .latest(order.identity().id())
                .filter(request -> request.decision() == CancellationRequest.Decision.PENDING)
                .ifPresent(
                        request ->
                                cancellations.answer(
                                        request.id(),
                                        null,
                                        CancellationRequest.Decision.CLOSED,
                                        closedAt));
    }
}
