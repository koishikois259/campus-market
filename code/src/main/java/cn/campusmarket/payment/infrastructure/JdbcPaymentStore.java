package cn.campusmarket.payment.infrastructure;

import cn.campusmarket.payment.application.PaymentChannel;
import cn.campusmarket.payment.application.PaymentStore;
import cn.campusmarket.payment.domain.PaymentRecord;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPaymentStore implements PaymentStore {
    private final JdbcTemplate jdbc;

    public JdbcPaymentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PaymentRecord> find(UUID orderId) {
        return jdbc.query(
                "SELECT * FROM order_payment WHERE order_id = ?",
                rows -> {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    var captured = rows.getObject("captured_at_utc", LocalDateTime.class);
                    return Optional.of(
                            new PaymentRecord(
                                    orderId,
                                    rows.getBigDecimal("amount"),
                                    captured == null ? null : captured.toInstant(ZoneOffset.UTC),
                                    PaymentRecord.Capture.valueOf(rows.getString("capture_state")),
                                    PaymentRecord.Work.valueOf(rows.getString("refund_state")),
                                    PaymentRecord.Work.valueOf(rows.getString("settlement_state")),
                                    rows.getString("refund_reason"),
                                    rows.getString("last_failure")));
                },
                orderId.toString());
    }

    @Override
    public void begin(UUID orderId, BigDecimal amount) {
        jdbc.update(
                "INSERT INTO order_payment (order_id, amount) VALUES (?, ?)",
                orderId.toString(),
                amount);
    }

    @Override
    public void capture(UUID orderId, PaymentRecord.Capture outcome, Instant capturedAt) {
        jdbc.update(
                "UPDATE order_payment SET capture_state = ?, captured_at_utc = ? WHERE order_id ="
                        + " ?",
                outcome.name(),
                capturedAt == null ? null : LocalDateTime.ofInstant(capturedAt, ZoneOffset.UTC),
                orderId.toString());
    }

    @Override
    public void requestRefund(UUID orderId, String reason) {
        jdbc.update(
                """
                UPDATE order_payment SET refund_state = 'PENDING', refund_reason = ?
                WHERE order_id = ? AND refund_state = 'NONE'
                """,
                reason,
                orderId.toString());
    }

    @Override
    public void finish(
            UUID orderId, PaymentChannel.Operation operation, PaymentChannel.Result result) {
        String sql =
                switch (operation) {
                    case REFUND ->
                            "UPDATE order_payment SET refund_state = ?, last_failure = ? WHERE"
                                    + " order_id = ?";
                    case SETTLE ->
                            "UPDATE order_payment SET settlement_state = ?, last_failure = ? WHERE"
                                    + " order_id = ?";
                    default -> throw new IllegalArgumentException("Unsupported funds operation");
                };
        jdbc.update(
                sql,
                result.name(),
                result == PaymentChannel.Result.FAILED ? operation.name() : null,
                orderId.toString());
    }

    @Override
    public List<UUID> pendingWork(int limit) {
        return jdbc.query(
                """
                SELECT p.order_id FROM order_payment p JOIN market_order o ON o.id = p.order_id
                WHERE p.refund_state = 'PENDING'
                   OR (o.status = 'COMPLETED' AND p.capture_state = 'SUCCEEDED'
                       AND p.settlement_state = 'NONE' AND p.refund_state = 'NONE')
                ORDER BY o.reserved_at_utc, p.order_id LIMIT ?
                """,
                (row, index) -> UUID.fromString(row.getString("order_id")),
                limit);
    }

    @Override
    public List<UUID> failedWork(int limit, int offset) {
        return jdbc.query(
                """
                SELECT p.order_id FROM order_payment p JOIN market_order o ON o.id = p.order_id
                WHERE p.refund_state = 'FAILED' OR p.settlement_state = 'FAILED'
                ORDER BY o.reserved_at_utc DESC, p.order_id LIMIT ? OFFSET ?
                """,
                (row, index) -> UUID.fromString(row.getString("order_id")),
                limit,
                offset);
    }
}
