package cn.campusmarket.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentRecord(
        UUID orderId,
        BigDecimal amount,
        Instant capturedAt,
        Capture capture,
        Work refund,
        Work settlement,
        String refundReason,
        String lastFailure) {
    public enum Capture {
        PENDING,
        FAILED,
        SUCCEEDED
    }

    public enum Work {
        NONE,
        PENDING,
        FAILED,
        SUCCEEDED
    }
}
