package cn.campusmarket.demo.web;

import cn.campusmarket.audit.application.AuditQuery;
import cn.campusmarket.audit.application.AuditQueryService;
import cn.campusmarket.audit.domain.OperationLog;
import cn.campusmarket.demo.application.DemoShop;
import cn.campusmarket.order.application.OrderService;
import cn.campusmarket.order.domain.CancellationRequest;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.order.domain.OrderSnapshot;
import cn.campusmarket.payment.application.PaymentService;
import cn.campusmarket.payment.application.PaymentStore;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.reservation.application.ReservationService;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo")
@RequestMapping("/api/demo/orders")
public class DemoTradeController {
    private final DemoShop shop;
    private final ReservationService reservations;
    private final OrderService orders;
    private final PaymentService payments;
    private final PaymentStore paymentRecords;
    private final AuditQueryService audit;

    public DemoTradeController(
            DemoShop shop,
            ReservationService reservations,
            OrderService orders,
            PaymentService payments,
            PaymentStore paymentRecords,
            AuditQueryService audit) {
        this.shop = shop;
        this.reservations = reservations;
        this.orders = orders;
        this.payments = payments;
        this.paymentRecords = paymentRecords;
        this.audit = audit;
    }

    @GetMapping
    public List<OrderSummary> list(
            HttpSession session, @RequestParam(defaultValue = "0") int offset) {
        long actor = actor(session);
        return orders.history(actor, 24, offset).stream()
                .map(order -> summaryOf(actor, order))
                .toList();
    }

    @GetMapping("/{id}")
    public OrderView detail(HttpSession session, @PathVariable UUID id) {
        return loadView(actor(session), id);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrderView reserve(HttpSession session, @RequestBody ReservationForm form) {
        if (form.requestId() == null || form.productId() == null || form.unitPrice() == null) {
            throw new IllegalArgumentException("A complete reservation is required");
        }
        long actor = actor(session);
        var request =
                new ReservationService.Request(
                        form.requestId(),
                        form.productId(),
                        form.version(),
                        form.unitPrice(),
                        form.quantity(),
                        form.option() == null ? null : form.option().toOption());
        return loadView(actor, reservations.reserve(actor, request).identity().id());
    }

    @PostMapping(path = "/{id}/step", consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrderView advance(
            HttpSession session, @PathVariable UUID id, @RequestBody StepForm form) {
        if (form.step() == null) {
            throw new IllegalArgumentException("Select an order action");
        }
        long actor = actor(session);
        MarketOrder updated =
                switch (form.step()) {
                    case ACCEPT -> orders.accept(actor, id);
                    case REJECT -> orders.reject(actor, id);
                    case CONFIRM -> orders.confirm(actor, id, form.version());
                    case HAND_OVER -> orders.recordMeetupHandover(actor, id);
                    case RECEIVE -> orders.confirmReceipt(actor, id);
                    case OFFLINE_PAID -> payments.confirmOffline(actor, id);
                };
        return viewOf(actor, updated);
    }

    @PostMapping(path = "/{id}/proposal", consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrderView propose(
            HttpSession session, @PathVariable UUID id, @RequestBody OptionForm form) {
        long actor = actor(session);
        orders.propose(actor, id, form.toOption());
        return loadView(actor, id);
    }

    @PostMapping(path = "/{id}/payment", consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrderView pay(
            HttpSession session, @PathVariable UUID id, @RequestBody PaymentForm form) {
        if (form.succeeded() == null) {
            throw new IllegalArgumentException("Select a simulated payment result");
        }
        long actor = actor(session);
        var payment = payments.beginOnline(actor, id);
        if (payment.isPresent()) {
            payments.applySimulatedResult(id, payment.get().amount(), form.succeeded());
        }
        return loadView(actor, id);
    }

    @PostMapping(path = "/{id}/cancellation", consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrderView requestCancellation(
            HttpSession session, @PathVariable UUID id, @RequestBody CancellationForm form) {
        long actor = actor(session);
        orders.requestCancellation(actor, id, form.reason());
        return loadView(actor, id);
    }

    @PostMapping(path = "/{id}/cancellation/answer", consumes = MediaType.APPLICATION_JSON_VALUE)
    public OrderView answerCancellation(
            HttpSession session, @PathVariable UUID id, @RequestBody CancellationAnswer form) {
        if (form.agree() == null) {
            throw new IllegalArgumentException("Select a cancellation decision");
        }
        long actor = actor(session);
        orders.answerCancellation(actor, id, form.requestId(), form.agree());
        return loadView(actor, id);
    }

    private long actor(HttpSession session) {
        return shop.viewer(DemoCatalogController.persona(session)).accountId();
    }

    private OrderView loadView(long actor, UUID id) {
        return viewOf(actor, orders.find(actor, id));
    }

    private OrderView viewOf(long actor, MarketOrder order) {
        UUID id = order.identity().id();
        var filter = new AuditQuery(null, null, null, null, id, 30, 0);
        return new OrderView(
                summaryOf(actor, order),
                order.snapshot(),
                order.progress(),
                order.paymentMethod(),
                order.deliveryMethod(),
                order.acceptanceDeadline(),
                order.paymentDeadline(),
                orders.cancellation(actor, id).orElse(null),
                paymentRecords.find(id).orElse(null),
                audit.search(actor, filter));
    }

    private OrderSummary summaryOf(long actor, MarketOrder order) {
        var id = order.identity();
        return OrderSummary.of(
                actor, order, shop.labelFor(id.buyerId()), shop.labelFor(id.sellerId()));
    }

    public enum Step {
        ACCEPT,
        REJECT,
        CONFIRM,
        HAND_OVER,
        RECEIVE,
        OFFLINE_PAID
    }

    public record StepForm(Step step, long version) {}

    public record OptionForm(TradeTerms.Payment payment, TradeTerms.Delivery delivery) {
        TradeTerms.Option toOption() {
            if (delivery == null) {
                throw new IllegalArgumentException("A delivery method is required");
            }
            return new TradeTerms.Option(Optional.ofNullable(payment), delivery);
        }
    }

    public record ReservationForm(
            UUID requestId,
            UUID productId,
            long version,
            BigDecimal unitPrice,
            int quantity,
            OptionForm option) {}

    public record PaymentForm(Boolean succeeded) {}

    public record CancellationForm(String reason) {}

    public record CancellationAnswer(long requestId, Boolean agree) {}

    public record OrderSummary(
            UUID id,
            UUID productId,
            String title,
            int quantity,
            BigDecimal total,
            MarketOrder.Status status,
            boolean buyer,
            String buyerLabel,
            String sellerLabel,
            Instant reservedAt) {
        static OrderSummary of(
                long actor, MarketOrder order, String buyerLabel, String sellerLabel) {
            var id = order.identity();
            var snapshot = order.snapshot();
            return new OrderSummary(
                    id.id(),
                    id.productId(),
                    snapshot.title(),
                    snapshot.quantity(),
                    snapshot.total(),
                    order.status(),
                    actor == id.buyerId(),
                    buyerLabel,
                    sellerLabel,
                    id.reservedAt());
        }
    }

    public record OrderView(
            OrderSummary order,
            OrderSnapshot snapshot,
            MarketOrder.Progress progress,
            TradeTerms.Payment paymentMethod,
            TradeTerms.Delivery deliveryMethod,
            Instant acceptanceDeadline,
            Instant paymentDeadline,
            CancellationRequest cancellation,
            PaymentRecord payment,
            List<OperationLog> events) {}
}
