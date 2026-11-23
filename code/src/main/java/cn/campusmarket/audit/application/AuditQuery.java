package cn.campusmarket.audit.application;

import cn.campusmarket.audit.domain.OperationLog.Action;
import java.time.Instant;
import java.util.UUID;

public record AuditQuery(
        Long actorId,
        Instant fromInclusive,
        Instant untilExclusive,
        Action action,
        UUID orderId,
        int limit,
        int offset) {
    public AuditQuery {
        if (fromInclusive != null
                && untilExclusive != null
                && !fromInclusive.isBefore(untilExclusive)) {
            throw new IllegalArgumentException("The log period must have a positive length");
        }
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid page");
        }
    }
}
