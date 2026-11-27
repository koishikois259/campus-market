package cn.campusmarket.order.domain;

import cn.campusmarket.product.domain.TradeTerms;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** An order and its one-to-one reservation share a lifecycle and a database row. */
public final class MarketOrder {
    public enum Status {
        AWAITING_SELLER,
        NEGOTIATING,
        AWAITING_PAYMENT,
        AWAITING_DELIVERY,
        COMPLETED,
        CANCELLED
    }

    public record Identity(
            UUID id,
            UUID productId,
            long buyerId,
            long sellerId,
            UUID requestId,
            Instant reservedAt) {}

    public record Progress(
            Status status,
            Instant acceptedAt,
            TradeProposal proposal,
            Instant paymentStartedAt,
            Instant paidAt,
            Instant receivedAt,
            Instant closedAt,
            String closedReason,
            Instant pickedUpAt,
            Instant handedOverAt,
            boolean switchedToMeetup,
            String deliveryException,
            boolean sellerStockUnavailable) {}

    private final Identity identity;
    private final OrderSnapshot snapshot;
    private Status status;
    private Instant acceptedAt;
    private TradeProposal proposal;
    private Instant paymentStartedAt;
    private Instant paidAt;
    private Instant receivedAt;
    private Instant closedAt;
    private String closedReason;
    private Instant pickedUpAt;
    private Instant handedOverAt;
    private boolean switchedToMeetup;
    private String deliveryException;
    private boolean sellerStockUnavailable;

    public MarketOrder(Identity identity, OrderSnapshot snapshot, Progress progress) {
        this.identity = identity;
        this.snapshot = snapshot;
        status = progress.status();
        acceptedAt = progress.acceptedAt();
        proposal = progress.proposal();
        paymentStartedAt = progress.paymentStartedAt();
        paidAt = progress.paidAt();
        receivedAt = progress.receivedAt();
        closedAt = progress.closedAt();
        closedReason = progress.closedReason();
        pickedUpAt = progress.pickedUpAt();
        handedOverAt = progress.handedOverAt();
        switchedToMeetup = progress.switchedToMeetup();
        deliveryException = progress.deliveryException();
        sellerStockUnavailable = progress.sellerStockUnavailable();
    }

    public static MarketOrder reserved(Identity identity, OrderSnapshot snapshot) {
        var order =
                new MarketOrder(
                        identity,
                        snapshot,
                        new Progress(
                                Status.AWAITING_SELLER,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                false,
                                null,
                                false));
        if (snapshot.terms().acceptance() == TradeTerms.Acceptance.SKIPPED) {
            order.beginAcceptedTrade(identity.reservedAt());
        }
        return order;
    }

    public void accept(Instant now) {
        if (status == Status.CANCELLED) {
            throw new IllegalStateException("A cancelled order cannot be accepted");
        }
        if (acceptedAt != null) {
            return;
        }
        require(Status.AWAITING_SELLER);
        if (expireAcceptance(now)) {
            return;
        }
        beginAcceptedTrade(now);
    }

    private void beginAcceptedTrade(Instant now) {
        acceptedAt = now;
        if (snapshot.terms().confirmation() == TradeTerms.Confirmation.REQUIRED) {
            status = Status.NEGOTIATING;
        } else {
            startExecution(snapshot.selection(), now);
        }
    }

    public void reject(Instant now) {
        if (status == Status.CANCELLED && "SELLER_REJECTED".equals(closedReason)) {
            return;
        }
        require(Status.AWAITING_SELLER);
        if (!expireAcceptance(now)) {
            cancel(now, "SELLER_REJECTED");
        }
    }

    public boolean expireAcceptance(Instant now) {
        Instant deadline = acceptanceDeadline();
        if (status != Status.AWAITING_SELLER || deadline == null || now.isBefore(deadline)) {
            return false;
        }
        cancel(now, "SELLER_TIMEOUT");
        return true;
    }

    public void propose(TradeTerms.Option option) {
        require(Status.NEGOTIATING);
        if (!TradeTerms.supportsOption(snapshot.terms().type(), option)) {
            throw new IllegalArgumentException("Incompatible trade option");
        }
        proposal = TradeProposal.next(proposal, option);
    }

    public void confirm(long version, boolean buyer, Instant now) {
        if (status == Status.CANCELLED) {
            throw new IllegalStateException("A cancelled order cannot be confirmed");
        }
        if (status != Status.NEGOTIATING
                && proposal != null
                && proposal.agreed()
                && proposal.version() == version) {
            return;
        }
        require(Status.NEGOTIATING);
        if (proposal == null) {
            throw new IllegalStateException("There is no proposal to confirm");
        }
        proposal = proposal.confirm(version, buyer, now);
        if (proposal.agreed()) {
            startExecution(proposal.option(), now);
        }
    }

    private void startExecution(TradeTerms.Option option, Instant now) {
        if (option.payment().orElse(null) == TradeTerms.Payment.ONLINE) {
            status = Status.AWAITING_PAYMENT;
            paymentStartedAt = now;
        } else {
            status = Status.AWAITING_DELIVERY;
        }
    }

    public boolean expirePayment(Instant now) {
        if (status != Status.AWAITING_PAYMENT || now.isBefore(paymentDeadline())) {
            return false;
        }
        cancel(now, "PAYMENT_TIMEOUT");
        return true;
    }

    public boolean expire(Instant now) {
        return expireAcceptance(now) || expirePayment(now);
    }

    public void requireOrdinaryCancellation() {
        if (terminal()
                || paidAt != null
                || receivedAt != null
                || pickedUpAt != null
                || handedOverAt != null
                || sellerStockUnavailable) {
            throw new IllegalStateException("The order no longer allows ordinary cancellation");
        }
    }

    public void cancelByAgreement(Instant now, String reason) {
        requireOrdinaryCancellation();
        cancel(now, reason);
    }

    public void recordOnlinePayment(Instant now) {
        require(Status.AWAITING_PAYMENT);
        if (!now.isBefore(paymentDeadline())) {
            throw new IllegalStateException("Payment deadline has passed");
        }
        paidAt = now;
        status = Status.AWAITING_DELIVERY;
    }

    public void recordOfflinePayment(Instant now) {
        if (paymentMethod() != TradeTerms.Payment.IN_PERSON) {
            throw new IllegalStateException("This is not an in-person sale");
        }
        if (paidAt != null) {
            return;
        }
        require(Status.AWAITING_DELIVERY);
        paidAt = now;
        completeIfReady(now);
    }

    public void confirmReceipt(Instant now) {
        if (receivedAt != null && status != Status.CANCELLED) {
            return;
        }
        require(Status.AWAITING_DELIVERY);
        if (deliveryException != null
                || (deliveryMethod() == TradeTerms.Delivery.PLATFORM && handedOverAt == null)) {
            throw new IllegalStateException("Delivery is not ready for receipt confirmation");
        }
        receivedAt = now;
        completeIfReady(now);
    }

    public void recordMeetupHandover(Instant now) {
        if (deliveryMethod() != TradeTerms.Delivery.MEETUP) {
            throw new IllegalStateException("The order does not use meetup delivery");
        }
        if (handedOverAt != null && status != Status.CANCELLED) {
            return;
        }
        require(Status.AWAITING_DELIVERY);
        if (deliveryException != null) {
            throw new IllegalStateException("Resolve the delivery exception first");
        }
        handedOverAt = now;
    }

    private void completeIfReady(Instant now) {
        if (receivedAt != null && (paidAt != null || isGift())) {
            status = Status.COMPLETED;
            closedAt = now;
        }
    }

    public void pickUp(Instant now) {
        requirePlatformDelivery();
        pickedUpAt = now;
    }

    public void handOver(Instant now) {
        requirePlatformDelivery();
        if (pickedUpAt == null) {
            throw new IllegalStateException("Pickup is required before handover");
        }
        handedOverAt = now;
    }

    public void requirePlatformDelivery() {
        require(Status.AWAITING_DELIVERY);
        if (deliveryMethod() != TradeTerms.Delivery.PLATFORM || deliveryException != null) {
            throw new IllegalStateException("Platform delivery is unavailable");
        }
    }

    public void recordDeliveryException(String reason, boolean sellerCannotSupplyGoods) {
        require(Status.AWAITING_DELIVERY);
        if (receivedAt != null || handedOverAt != null || deliveryException != null) {
            throw new IllegalStateException("Cannot report a new delivery exception");
        }
        if (sellerCannotSupplyGoods && hasGoodsWithCourier()) {
            throw new IllegalStateException("Goods are already with the courier");
        }
        deliveryException = reason;
        sellerStockUnavailable = sellerCannotSupplyGoods;
    }

    public void switchToMeetup(boolean goodsReturned) {
        require(Status.AWAITING_DELIVERY);
        if (deliveryMethod() != TradeTerms.Delivery.PLATFORM
                || deliveryException == null
                || ((sellerStockUnavailable || pickedUpAt != null) && !goodsReturned)) {
            throw new IllegalStateException("A failed delivery and verified return are required");
        }
        switchedToMeetup = true;
        deliveryException = null;
        sellerStockUnavailable = false;
    }

    public void cancelAfterDeliveryException(Instant now, boolean goodsAccountedFor) {
        require(Status.AWAITING_DELIVERY);
        if (deliveryException == null || (hasGoodsWithCourier() && !goodsAccountedFor)) {
            throw new IllegalStateException("The delivery exception must be verified first");
        }
        cancel(now, deliveryException);
    }

    public TradeTerms.Payment paymentMethod() {
        var option = executionOption();
        return option == null ? null : option.payment().orElse(null);
    }

    public TradeTerms.Delivery deliveryMethod() {
        var option = executionOption();
        return switchedToMeetup
                ? TradeTerms.Delivery.MEETUP
                : option == null ? null : option.delivery();
    }

    private TradeTerms.Option executionOption() {
        if (snapshot.selection() != null) {
            return snapshot.selection();
        }
        return proposal != null && proposal.agreed() ? proposal.option() : null;
    }

    public boolean isGift() {
        return snapshot.terms().type() == TradeTerms.Type.GIFT;
    }

    public boolean terminal() {
        return status == Status.CANCELLED || status == Status.COMPLETED;
    }

    public boolean hasLeftSeller() {
        return pickedUpAt != null || handedOverAt != null || receivedAt != null;
    }

    /** Pickup stays in the history after a verified return and a switch to meetup. */
    public boolean hasGoodsWithCourier() {
        return deliveryMethod() == TradeTerms.Delivery.PLATFORM
                && pickedUpAt != null
                && handedOverAt == null;
    }

    /** Time of the recorded milestone that closes a pending ordinary cancellation. */
    public Instant cancellationClosureTime() {
        if (closedAt != null) {
            return closedAt;
        }
        if (paidAt != null) {
            return paidAt;
        }
        if (receivedAt != null) {
            return receivedAt;
        }
        return pickedUpAt != null ? pickedUpAt : handedOverAt;
    }

    public boolean returnsStockOnClosure() {
        return status == Status.CANCELLED && !hasLeftSeller() && !sellerStockUnavailable;
    }

    private void cancel(Instant now, String reason) {
        status = Status.CANCELLED;
        closedAt = now;
        closedReason = reason;
    }

    private void require(Status expected) {
        if (status != expected) {
            throw new IllegalStateException("This action requires " + expected);
        }
    }

    public Instant acceptanceDeadline() {
        return snapshot.terms().acceptance() == TradeTerms.Acceptance.SKIPPED
                ? null
                : identity.reservedAt().plus(Duration.ofHours(24));
    }

    public Instant paymentDeadline() {
        return paymentStartedAt == null ? null : paymentStartedAt.plus(Duration.ofMinutes(30));
    }

    public Identity identity() {
        return identity;
    }

    public OrderSnapshot snapshot() {
        return snapshot;
    }

    public Status status() {
        return status;
    }

    public Progress progress() {
        return new Progress(
                status,
                acceptedAt,
                proposal,
                paymentStartedAt,
                paidAt,
                receivedAt,
                closedAt,
                closedReason,
                pickedUpAt,
                handedOverAt,
                switchedToMeetup,
                deliveryException,
                sellerStockUnavailable);
    }
}
