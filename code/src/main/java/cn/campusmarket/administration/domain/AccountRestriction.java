package cn.campusmarket.administration.domain;

import java.time.Instant;
import java.util.UUID;

/** Each adjustment opens a new restriction and preserves the previous decision. */
public record AccountRestriction(
        UUID id,
        long accountId,
        long administratorId,
        Instant start,
        Instant end,
        String reason,
        Release release) {
    public AccountRestriction {
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("A restriction must end after its start");
        }
        reason = Report.requireReason(reason);
    }

    public record Release(long administratorId, Instant at, String reason) {
        public Release {
            reason = Report.requireReason(reason);
        }
    }
}
