package cn.campusmarket.reservation.application;

import cn.campusmarket.administration.application.TradingRestrictions;
import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.order.application.OrderStore;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.order.domain.OrderSnapshot;
import cn.campusmarket.product.application.ProductStore;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReservationService {
    public record Request(
            UUID requestId,
            UUID productId,
            long version,
            BigDecimal price,
            int quantity,
            TradeTerms.Option selection) {
        public Request {
            Objects.requireNonNull(requestId);
            Objects.requireNonNull(productId);
            Objects.requireNonNull(price);
            if (quantity <= 0) {
                throw new IllegalArgumentException("Quantity must be positive");
            }
        }
    }

    private final ProductStore products;
    private final OrderStore orders;
    private final UserAccountStore accounts;
    private final AccessPolicy access;
    private final Clock clock;
    private final TradingRestrictions restrictions;

    public ReservationService(
            ProductStore products,
            OrderStore orders,
            UserAccountStore accounts,
            AccessPolicy access,
            Clock clock,
            TradingRestrictions restrictions) {
        this.products = products;
        this.orders = orders;
        this.accounts = accounts;
        this.access = access;
        this.clock = clock;
        this.restrictions = restrictions;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @Audited(value = Action.ORDER_RESERVED, subject = Subject.ORDER)
    public MarketOrder reserve(long buyerId, Request request) {
        var buyer = accounts.findById(buyerId);
        if (buyer.isEmpty()) {
            throw new SecurityException("A verified buyer is required");
        }
        var previous = orders.findRequest(buyerId, request.requestId());
        if (previous.isPresent()) {
            return verifyReplay(previous.get(), request);
        }
        var product =
                products.findForUpdate(request.productId())
                        .orElseThrow(() -> new NoSuchElementException("Product does not exist"));
        previous = orders.findRequest(buyerId, request.requestId());
        if (previous.isPresent()) {
            return verifyReplay(previous.get(), request);
        }
        if (!access.canReserveProduct(buyer, product.sellerId())) {
            throw new SecurityException("Cannot reserve your own product");
        }
        restrictions.requireReservationAllowed(product.id(), buyerId, product.sellerId());
        product.reserve(request.version(), request.quantity());
        var snapshot = OrderSnapshot.capture(product, request.quantity(), request.selection());
        if (snapshot.terms().unitPrice().compareTo(request.price()) != 0) {
            throw new IllegalStateException("The displayed price has changed");
        }
        var identity =
                new MarketOrder.Identity(
                        UUID.randomUUID(),
                        product.id(),
                        buyerId,
                        product.sellerId(),
                        request.requestId(),
                        clock.instant());
        var order = MarketOrder.reserved(identity, snapshot);
        try {
            orders.insert(order);
        } catch (DuplicateKeyException duplicate) {
            var winner =
                    orders.findRequest(buyerId, request.requestId()).orElseThrow(() -> duplicate);
            return verifyReplay(winner, request);
        }
        products.update(product, request.version());
        return order;
    }

    private static MarketOrder verifyReplay(MarketOrder order, Request request) {
        var snapshot = order.snapshot();
        if (!order.identity().productId().equals(request.productId())
                || snapshot.productVersion() != request.version()
                || snapshot.quantity() != request.quantity()
                || snapshot.terms().unitPrice().compareTo(request.price()) != 0
                || !Objects.equals(snapshot.selection(), request.selection())) {
            throw new IllegalArgumentException(
                    "Request ID already belongs to a different reservation");
        }
        return order;
    }
}
