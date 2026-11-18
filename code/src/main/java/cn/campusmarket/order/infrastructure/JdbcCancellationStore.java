package cn.campusmarket.order.infrastructure;

import cn.campusmarket.order.application.CancellationStore;
import cn.campusmarket.order.domain.CancellationRequest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCancellationStore implements CancellationStore {
    private final JdbcTemplate jdbc;

    public JdbcCancellationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<CancellationRequest> latest(UUID orderId) {
        return jdbc.query(
                """
                SELECT * FROM order_cancellation WHERE order_id = ? ORDER BY id DESC LIMIT 1
                """,
                rows -> {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    var answered = rows.getObject("answered_at_utc", LocalDateTime.class);
                    return Optional.of(
                            new CancellationRequest(
                                    rows.getLong("id"),
                                    rows.getLong("requester"),
                                    rows.getString("reason"),
                                    rows.getObject("requested_at_utc", LocalDateTime.class)
                                            .toInstant(ZoneOffset.UTC),
                                    rows.getObject("responder", Long.class),
                                    CancellationRequest.Decision.valueOf(
                                            rows.getString("decision")),
                                    answered == null ? null : answered.toInstant(ZoneOffset.UTC)));
                },
                orderId.toString());
    }

    @Override
    public void insert(UUID orderId, long requester, String reason, Instant now) {
        jdbc.update(
                """
                INSERT INTO order_cancellation
                    (order_id, requester, reason, requested_at_utc, decision)
                VALUES (?, ?, ?, ?, 'PENDING')
                """,
                orderId.toString(),
                requester,
                reason,
                LocalDateTime.ofInstant(now, ZoneOffset.UTC));
    }

    @Override
    public void answer(
            long requestId, Long responder, CancellationRequest.Decision decision, Instant now) {
        jdbc.update(
                """
                UPDATE order_cancellation SET responder = ?, decision = ?, answered_at_utc = ?
                WHERE id = ? AND decision = 'PENDING'
                """,
                responder,
                decision.name(),
                LocalDateTime.ofInstant(now, ZoneOffset.UTC),
                requestId);
    }
}
