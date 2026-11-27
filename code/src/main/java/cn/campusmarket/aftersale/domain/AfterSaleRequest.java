package cn.campusmarket.aftersale.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One return request owns its lifecycle and the immutable quantity and price agreed at purchase.
 */
public record AfterSaleRequest(
        Claim claim, Status status, Instant refundedAt, String refundFailure) {
    public enum Status {
        AWAITING_SELLER,
        SELLER_REJECTED,
        ADMIN_REVIEW,
        AWAITING_RETURN,
        AWAITING_INSPECTION,
        RETURN_EXCEPTION,
        REFUNDING,
        REFUNDED,
        DENIED
    }

    public record Claim(
            UUID id,
            UUID orderId,
            UUID submissionId,
            int quantity,
            BigDecimal amount,
            String reason,
            Instant submittedAt) {}

    public static AfterSaleRequest submitted(Claim claim) {
        return new AfterSaleRequest(claim, Status.AWAITING_SELLER, null, null);
    }

    public Instant sellerReplyDeadline() {
        return claim.submittedAt().plus(Duration.ofHours(48));
    }

    public AfterSaleRequest sellerReply(boolean approved) {
        require(Status.AWAITING_SELLER);
        return advance(approved ? Status.AWAITING_RETURN : Status.SELLER_REJECTED);
    }

    public AfterSaleRequest askForReview(Instant now) {
        if (status != Status.SELLER_REJECTED
                && !(status == Status.AWAITING_SELLER && !now.isBefore(sellerReplyDeadline()))) {
            throw new IllegalStateException("Seller rejection or an overdue reply is required");
        }
        return advance(Status.ADMIN_REVIEW);
    }

    public AfterSaleRequest resolveReview(boolean approved) {
        require(Status.ADMIN_REVIEW);
        return advance(approved ? Status.AWAITING_RETURN : Status.DENIED);
    }

    public AfterSaleRequest registerReturn() {
        require(Status.AWAITING_RETURN);
        return advance(Status.AWAITING_INSPECTION);
    }

    public AfterSaleRequest inspect(boolean accepted) {
        require(Status.AWAITING_INSPECTION);
        return advance(accepted ? Status.REFUNDING : Status.RETURN_EXCEPTION);
    }

    public AfterSaleRequest resolveReturnException(boolean sendBackForInspection) {
        require(Status.RETURN_EXCEPTION);
        return advance(sendBackForInspection ? Status.AWAITING_INSPECTION : Status.DENIED);
    }

    public AfterSaleRequest closeRejectedRequest() {
        require(Status.SELLER_REJECTED);
        return advance(Status.DENIED);
    }

    public AfterSaleRequest refundFailed(String failure) {
        require(Status.REFUNDING);
        return new AfterSaleRequest(claim, status, null, Objects.requireNonNull(failure));
    }

    public AfterSaleRequest refunded(Instant at) {
        require(Status.REFUNDING);
        return new AfterSaleRequest(claim, Status.REFUNDED, Objects.requireNonNull(at), null);
    }

    public AfterSaleRequest sellerFundsReturned() {
        require(Status.REFUNDING);
        return advance(Status.REFUNDING);
    }

    public boolean closed() {
        return status == Status.DENIED || status == Status.REFUNDED;
    }

    private AfterSaleRequest advance(Status next) {
        return new AfterSaleRequest(claim, next, null, null);
    }

    private void require(Status expected) {
        if (status != expected) {
            throw new IllegalStateException("After-sale request must be " + expected);
        }
    }
}
