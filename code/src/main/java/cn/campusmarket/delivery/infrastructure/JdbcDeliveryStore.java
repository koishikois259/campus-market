package cn.campusmarket.delivery.infrastructure;

import cn.campusmarket.delivery.application.DeliveryStore;
import cn.campusmarket.delivery.domain.DeliveryIssue;
import cn.campusmarket.delivery.domain.DeliveryTask;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDeliveryStore implements DeliveryStore {
    private final JdbcTemplate jdbc;

    public JdbcDeliveryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<DeliveryTask> task(UUID orderId) {
        return jdbc.query(
                "SELECT * FROM delivery_task WHERE order_id = ?",
                rows -> rows.next() ? Optional.of(readTask(rows)) : Optional.empty(),
                orderId.toString());
    }

    @Override
    public List<DeliveryTask> assignedTo(long assignee, int limit, int offset) {
        return jdbc.query(
                """
                SELECT * FROM delivery_task WHERE assignee = ?
                ORDER BY assigned_at_utc DESC, order_id LIMIT ? OFFSET ?
                """,
                (row, index) -> readTask(row),
                assignee,
                limit,
                offset);
    }

    @Override
    public void insertTask(DeliveryTask task) {
        jdbc.update(
                """
                INSERT INTO delivery_task (order_id, assignee, assigned_by, assigned_at_utc, status)
                VALUES (?, ?, ?, ?, ?)
                """,
                task.orderId().toString(),
                task.assignee(),
                task.assignedBy(),
                utc(task.assignedAt()),
                task.status().name());
    }

    @Override
    public void saveTask(DeliveryTask task) {
        jdbc.update(
                """
                UPDATE delivery_task
                SET picked_at_utc = ?, handed_at_utc = ?, status = ?
                WHERE order_id = ?
                """,
                utc(task.pickedAt()),
                utc(task.handedAt()),
                task.status().name(),
                task.orderId().toString());
    }

    @Override
    public void report(
            UUID orderId, long actor, String reason, DeliveryIssue.GoodsState goods, Instant now) {
        jdbc.update(
                """
                INSERT INTO delivery_issue
                    (order_id, reported_by, reason, reported_at_utc, goods_state)
                VALUES (?, ?, ?, ?, ?)
                """,
                orderId.toString(),
                actor,
                reason,
                utc(now),
                goods.name());
    }

    @Override
    public Optional<DeliveryIssue> latestIssue(UUID orderId) {
        return jdbc.query(
                """
                SELECT * FROM delivery_issue WHERE order_id = ? ORDER BY id DESC LIMIT 1
                """,
                rows -> rows.next() ? Optional.of(readIssue(rows)) : Optional.empty(),
                orderId.toString());
    }

    @Override
    public void saveIssue(DeliveryIssue issue) {
        jdbc.update(
                """
                UPDATE delivery_issue SET goods_state = ?, verified_by = ?, verification_note = ?,
                  verified_at_utc = ?, buyer_agreed_at_utc = ?, seller_agreed_at_utc = ?,
                  resolution = ?, resolved_at_utc = ?, resolved_by = ?, resolution_note = ?
                WHERE id = ?
                """,
                issue.goods().name(),
                issue.verifiedBy(),
                issue.verificationNote(),
                utc(issue.verifiedAt()),
                utc(issue.buyerAgreedAt()),
                utc(issue.sellerAgreedAt()),
                issue.resolution().name(),
                utc(issue.resolvedAt()),
                issue.resolvedBy(),
                issue.resolutionNote(),
                issue.id());
    }

    private static DeliveryTask readTask(ResultSet row) throws SQLException {
        return new DeliveryTask(
                UUID.fromString(row.getString("order_id")),
                row.getLong("assignee"),
                row.getLong("assigned_by"),
                time(row, "assigned_at_utc"),
                time(row, "picked_at_utc"),
                time(row, "handed_at_utc"),
                DeliveryTask.Status.valueOf(row.getString("status")));
    }

    private static DeliveryIssue readIssue(ResultSet row) throws SQLException {
        return new DeliveryIssue(
                row.getLong("id"),
                UUID.fromString(row.getString("order_id")),
                row.getLong("reported_by"),
                row.getString("reason"),
                time(row, "reported_at_utc"),
                DeliveryIssue.GoodsState.valueOf(row.getString("goods_state")),
                row.getObject("verified_by", Long.class),
                row.getString("verification_note"),
                time(row, "verified_at_utc"),
                time(row, "buyer_agreed_at_utc"),
                time(row, "seller_agreed_at_utc"),
                DeliveryIssue.Resolution.valueOf(row.getString("resolution")),
                time(row, "resolved_at_utc"),
                row.getObject("resolved_by", Long.class),
                row.getString("resolution_note"));
    }

    private static Instant time(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
