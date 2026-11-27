package cn.campusmarket.administration.domain;

import cn.campusmarket.product.domain.ProductImage;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record Report(
        UUID id, long reporterId, Submission submission, Instant submittedAt, Review review) {
    public enum TargetType {
        PRODUCT,
        ORDER
    }

    public enum Category {
        DESCRIPTION_MISMATCH,
        PROHIBITED_ITEM,
        TRADE_CONDUCT,
        OTHER
    }

    public enum Decision {
        DISMISS,
        RECORD_VIOLATION,
        RESTRICT_PRODUCT
    }

    public record Target(TargetType type, UUID id) {
        public Target {
            Objects.requireNonNull(type);
            Objects.requireNonNull(id);
        }
    }

    public record Submission(
            Target target, Category category, String description, List<ProductImage> evidence) {
        public Submission {
            Objects.requireNonNull(target);
            Objects.requireNonNull(category);
            description = requireReason(description);
            evidence = List.copyOf(evidence);
            if (evidence.size() > 5) {
                throw new IllegalArgumentException("A report accepts at most five evidence images");
            }
        }
    }

    public record Review(long reviewerId, Instant at, Decision decision, String reason) {
        public Review {
            Objects.requireNonNull(decision);
            reason = requireReason(reason);
        }
    }

    public Report reviewed(Review resolution) {
        if (review != null) {
            throw new IllegalStateException("The report has already been reviewed");
        }
        return new Report(id, reporterId, submission, submittedAt, resolution);
    }

    public static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A reason is required");
        }
        String trimmed = reason.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > 500) {
            throw new IllegalArgumentException("A reason may contain at most 500 characters");
        }
        return trimmed;
    }
}
