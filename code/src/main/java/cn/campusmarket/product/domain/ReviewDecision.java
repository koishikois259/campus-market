package cn.campusmarket.product.domain;

import java.util.Objects;

public record ReviewDecision(Outcome outcome, String reason) {
    public ReviewDecision {
        Objects.requireNonNull(outcome, "Review outcome is required");
        if (outcome == Outcome.REJECTED) {
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("A rejection needs a reason");
            }
            reason = reason.strip();
            if (reason.codePointCount(0, reason.length()) > 500) {
                throw new IllegalArgumentException("Rejection reason exceeds 500 characters");
            }
        } else if (reason != null) {
            throw new IllegalArgumentException("Approval does not carry a rejection reason");
        }
    }

    public static ReviewDecision approval() {
        return new ReviewDecision(Outcome.APPROVED, null);
    }

    public static ReviewDecision rejection(String reason) {
        return new ReviewDecision(Outcome.REJECTED, reason);
    }

    public enum Outcome {
        APPROVED,
        REJECTED
    }
}
