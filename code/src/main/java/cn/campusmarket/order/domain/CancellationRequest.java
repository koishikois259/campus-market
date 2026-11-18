package cn.campusmarket.order.domain;

import java.time.Instant;

public record CancellationRequest(
        long id,
        long requester,
        String reason,
        Instant requestedAt,
        Long responder,
        Decision decision,
        Instant answeredAt) {
    public enum Decision {
        PENDING,
        APPROVED,
        REJECTED,
        CLOSED
    }

    public static String requiredReason(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("A reason is required");
        }
        String reason = value.strip();
        if (reason.codePointCount(0, reason.length()) > 500) {
            throw new IllegalArgumentException("Reason exceeds 500 characters");
        }
        return reason;
    }
}
