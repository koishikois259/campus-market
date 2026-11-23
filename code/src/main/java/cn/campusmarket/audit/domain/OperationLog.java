package cn.campusmarket.audit.domain;

import java.time.Instant;
import java.util.UUID;

/** A missing actor identifies an automatic operation. */
public record OperationLog(
        Long actorId,
        Instant at,
        Action action,
        Subject subject,
        String subjectId,
        UUID orderId,
        Result result,
        String reason,
        boolean businessResult) {
    public enum Subject {
        PRODUCT,
        ORDER,
        AFTER_SALE,
        REPORT,
        ACCOUNT
    }

    public enum Result {
        SUCCEEDED,
        REJECTED,
        FAILED,
        NO_CHANGE
    }

    public enum Action {
        PRODUCT_REVISED,
        PRODUCT_SUBMITTED_FOR_REVIEW,
        PRODUCT_WITHDRAWN,
        PRODUCT_REVIEWED,
        ORDER_RESERVED,
        ORDER_ACCEPTED,
        ORDER_REJECTED,
        ORDER_EXPIRED,
        CANCELLATION_REQUESTED,
        CANCELLATION_ANSWERED,
        PLAN_PROPOSED,
        PLAN_CONFIRMED,
        MEETUP_HANDOVER_RECORDED,
        RECEIPT_CONFIRMED,
        DELIVERY_ASSIGNED,
        DELIVERY_PICKED_UP,
        DELIVERY_HANDED_OVER,
        DELIVERY_ISSUE_REPORTED,
        DELIVERY_GOODS_CHECKED,
        DELIVERY_SWITCH_APPROVED,
        DELIVERY_CANCELLATION_REVIEWED,
        PAYMENT_STARTED,
        PAYMENT_SIMULATED,
        PAYMENT_OFFLINE_CONFIRMED,
        FUNDS_PROCESSED,
        FUNDS_RETRIED,
        AFTER_SALE_SUBMITTED,
        AFTER_SALE_SELLER_REPLIED,
        AFTER_SALE_OVERDUE_REMINDER,
        AFTER_SALE_ESCALATED,
        AFTER_SALE_REVIEWED,
        AFTER_SALE_RETURN_RECORDED,
        AFTER_SALE_INSPECTED,
        AFTER_SALE_INSPECTION_REVIEWED,
        AFTER_SALE_SELLER_FUNDS_CONFIRMED,
        AFTER_SALE_REFUNDED_OFFLINE,
        AFTER_SALE_REFUNDED_SIMULATED,
        AFTER_SALE_REFUND_RETRIED,
        REPORT_SUBMITTED,
        REPORT_REVIEWED,
        ACCOUNT_RESTRICTED,
        ACCOUNT_RESTRICTION_RELEASED
    }
}
