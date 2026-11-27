package cn.campusmarket.delivery.domain;

import java.time.Instant;
import java.util.UUID;

public record DeliveryIssue(
        long id,
        UUID orderId,
        long reportedBy,
        String reason,
        Instant reportedAt,
        GoodsState goods,
        Long verifiedBy,
        String verificationNote,
        Instant verifiedAt,
        Instant buyerAgreedAt,
        Instant sellerAgreedAt,
        Resolution resolution,
        Instant resolvedAt,
        Long resolvedBy,
        String resolutionNote) {
    public enum GoodsState {
        NOT_PICKED,
        UNVERIFIED,
        RETURNED,
        DAMAGED,
        LOST
    }

    public enum Resolution {
        OPEN,
        MEETUP,
        CANCELLED
    }

    public DeliveryIssue verifyGoods(GoodsState outcome, long admin, String note, Instant now) {
        requireOpen();
        if (goods == GoodsState.NOT_PICKED
                || (outcome != GoodsState.RETURNED
                        && outcome != GoodsState.DAMAGED
                        && outcome != GoodsState.LOST)) {
            throw new IllegalArgumentException("A valid outcome for picked-up goods is required");
        }
        return new DeliveryIssue(
                id,
                orderId,
                reportedBy,
                reason,
                reportedAt,
                outcome,
                admin,
                note,
                now,
                null,
                null,
                resolution,
                null,
                null,
                null);
    }

    public DeliveryIssue agreeToMeetup(boolean buyer, Instant now) {
        requireOpen();
        if (goods != GoodsState.NOT_PICKED && goods != GoodsState.RETURNED) {
            throw new IllegalStateException("Meetup requires goods available to the seller");
        }
        return new DeliveryIssue(
                id,
                orderId,
                reportedBy,
                reason,
                reportedAt,
                goods,
                verifiedBy,
                verificationNote,
                verifiedAt,
                buyer && buyerAgreedAt == null ? now : buyerAgreedAt,
                !buyer && sellerAgreedAt == null ? now : sellerAgreedAt,
                resolution,
                null,
                null,
                null);
    }

    public boolean agreed() {
        return buyerAgreedAt != null && sellerAgreedAt != null;
    }

    public DeliveryIssue resolve(Resolution result, Long actor, String note, Instant now) {
        requireOpen();
        if (goods == GoodsState.UNVERIFIED) {
            throw new IllegalStateException("Goods disposition has not been verified");
        }
        return new DeliveryIssue(
                id,
                orderId,
                reportedBy,
                reason,
                reportedAt,
                goods,
                verifiedBy,
                verificationNote,
                verifiedAt,
                buyerAgreedAt,
                sellerAgreedAt,
                result,
                now,
                actor,
                note);
    }

    private void requireOpen() {
        if (resolution != Resolution.OPEN) {
            throw new IllegalStateException("Delivery issue is already resolved");
        }
    }
}
