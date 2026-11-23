package cn.campusmarket.aftersale.infrastructure;

import cn.campusmarket.aftersale.application.AfterSaleStore;
import cn.campusmarket.aftersale.domain.AfterSaleRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAfterSaleStore implements AfterSaleStore {
    private final JdbcTemplate jdbc;

    public JdbcAfterSaleStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<AfterSaleRequest> find(UUID orderId, UUID requestId) {
        return one(
                "SELECT * FROM after_sale_request WHERE order_id = ? AND id = ?",
                orderId,
                requestId);
    }

    @Override
    public Optional<AfterSaleRequest> findSubmission(UUID orderId, UUID submissionId) {
        return one(
                "SELECT * FROM after_sale_request WHERE order_id = ? AND submission_id = ?",
                orderId,
                submissionId);
    }

    private Optional<AfterSaleRequest> one(String sql, UUID orderId, UUID value) {
        return jdbc.query(
                sql,
                rows -> rows.next() ? Optional.of(read(rows)) : Optional.empty(),
                orderId.toString(),
                value.toString());
    }

    @Override
    public List<AfterSaleRequest> forOrder(UUID orderId) {
        return jdbc.query(
                """
                SELECT * FROM after_sale_request WHERE order_id = ? ORDER BY submitted_at_utc, id
                """,
                (row, index) -> read(row),
                orderId.toString());
    }

    @Override
    public long reservedQuantity(UUID orderId) {
        return jdbc.queryForObject(
                """
                SELECT COALESCE(SUM(quantity), 0) FROM after_sale_request
                WHERE order_id = ? AND status <> 'DENIED'
                """,
                Long.class,
                orderId.toString());
    }

    @Override
    public void insert(AfterSaleRequest request) {
        var claim = request.claim();
        jdbc.update(
                """
                INSERT INTO after_sale_request
                  (id, order_id, submission_id, quantity, amount, reason, submitted_at_utc, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                claim.id().toString(),
                claim.orderId().toString(),
                claim.submissionId().toString(),
                claim.quantity(),
                claim.amount(),
                claim.reason(),
                utc(claim.submittedAt()),
                request.status().name());
    }

    @Override
    public void save(AfterSaleRequest request) {
        jdbc.update(
                """
                UPDATE after_sale_request
                SET status = ?, refunded_at_utc = ?, refund_failure = ?
                WHERE id = ?
                """,
                request.status().name(),
                utc(request.refundedAt()),
                request.refundFailure(),
                request.claim().id().toString());
    }

    @Override
    public void append(UUID requestId, Activity activity) {
        jdbc.update(
                """
                INSERT INTO after_sale_activity
                    (request_id, actor_id, action, note, occurred_at_utc)
                VALUES (?, ?, ?, ?, ?)
                """,
                requestId.toString(),
                activity.actorId(),
                activity.action().name(),
                activity.note(),
                utc(activity.at()));
    }

    @Override
    public List<Activity> history(UUID requestId) {
        return jdbc.query(
                """
                SELECT * FROM after_sale_activity WHERE request_id = ? ORDER BY id
                """,
                (row, index) ->
                        new Activity(
                                row.getObject("actor_id", Long.class),
                                Action.valueOf(row.getString("action")),
                                row.getString("note"),
                                instant(row, "occurred_at_utc")),
                requestId.toString());
    }

    @Override
    public List<AfterSaleRequest> overdueSellerReplies(Instant now, int limit, int offset) {
        return jdbc.query(
                """
                SELECT * FROM after_sale_request
                WHERE status = 'AWAITING_SELLER' AND submitted_at_utc <= ?
                ORDER BY submitted_at_utc, id LIMIT ? OFFSET ?
                """,
                (row, index) -> read(row),
                utc(now.minus(48, ChronoUnit.HOURS)),
                limit,
                offset);
    }

    @Override
    public List<AfterSaleRequest> dueReplyReminders(Instant now, int limit) {
        return jdbc.query(
                """
                SELECT * FROM after_sale_request
                WHERE status = 'AWAITING_SELLER' AND submitted_at_utc <= ?
                    AND reply_reminded_at_utc IS NULL
                ORDER BY submitted_at_utc, id LIMIT ?
                """,
                (row, index) -> read(row),
                utc(now.minus(48, ChronoUnit.HOURS)),
                limit);
    }

    @Override
    public boolean markReplyReminded(UUID requestId, Instant at) {
        return jdbc.update(
                        """
                UPDATE after_sale_request SET reply_reminded_at_utc = ?
                WHERE id = ? AND reply_reminded_at_utc IS NULL
                """,
                        utc(at),
                        requestId.toString())
                == 1;
    }

    @Override
    public List<AfterSaleRequest> pendingOnlineRefunds(int limit) {
        return jdbc.query(
                """
                SELECT r.* FROM after_sale_request r JOIN order_payment p ON r.order_id = p.order_id
                WHERE r.status = 'REFUNDING' AND r.refund_failure IS NULL
                  AND p.capture_state = 'SUCCEEDED'
                  AND (p.settlement_state <> 'SUCCEEDED' OR EXISTS (
                    SELECT 1 FROM simulated_return_fund_effect f
                    WHERE f.order_id = r.order_id AND f.request_id = r.id
                      AND f.operation = 'SELLER_RETURN'
                  ))
                ORDER BY r.submitted_at_utc, r.id LIMIT ?
                """,
                (row, index) -> read(row),
                limit);
    }

    @Override
    public List<AfterSaleRequest> failedRefunds(int limit, int offset) {
        return jdbc.query(
                """
                SELECT * FROM after_sale_request
                WHERE status = 'REFUNDING' AND refund_failure IS NOT NULL
                ORDER BY submitted_at_utc, id LIMIT ? OFFSET ?
                """,
                (row, index) -> read(row),
                limit,
                offset);
    }

    @Override
    public Optional<UUID> relistDraft(UUID requestId) {
        return jdbc.query(
                "SELECT relist_product_id FROM after_sale_request WHERE id = ?",
                rows -> {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    return Optional.ofNullable(rows.getString("relist_product_id"))
                            .map(UUID::fromString);
                },
                requestId.toString());
    }

    @Override
    public void linkRelistDraft(UUID requestId, UUID productId) {
        jdbc.update(
                "UPDATE after_sale_request SET relist_product_id = ? WHERE id = ?",
                productId.toString(),
                requestId.toString());
    }

    private static AfterSaleRequest read(ResultSet row) throws SQLException {
        var claim =
                new AfterSaleRequest.Claim(
                        UUID.fromString(row.getString("id")),
                        UUID.fromString(row.getString("order_id")),
                        UUID.fromString(row.getString("submission_id")),
                        row.getInt("quantity"),
                        row.getBigDecimal("amount"),
                        row.getString("reason"),
                        instant(row, "submitted_at_utc"));
        return new AfterSaleRequest(
                claim,
                AfterSaleRequest.Status.valueOf(row.getString("status")),
                instant(row, "refunded_at_utc"),
                row.getString("refund_failure"));
    }

    private static LocalDateTime utc(Instant time) {
        return time == null ? null : LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var time = row.getObject(column, LocalDateTime.class);
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
