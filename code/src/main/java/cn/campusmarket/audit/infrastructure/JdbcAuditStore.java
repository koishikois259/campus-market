package cn.campusmarket.audit.infrastructure;

import cn.campusmarket.audit.application.AuditQuery;
import cn.campusmarket.audit.application.AuditStore;
import cn.campusmarket.audit.domain.OperationLog;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Result;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAuditStore implements AuditStore {
    private static final String INSERT_LOG =
            """
            INSERT INTO operation_log (actor_id, occurred_at_utc, action, subject_type,
                subject_id, order_id, result, reason, business_result)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String VIEWER_SCOPE =
            """
             AND (l.actor_id = :viewer OR (l.business_result = TRUE AND (
                    EXISTS (SELECT 1 FROM market_order o
                        WHERE o.id = l.order_id AND :viewer IN (o.buyer_id, o.seller_id))
                    OR (l.subject_type = 'PRODUCT' AND EXISTS (
                        SELECT 1 FROM market_product p
                        WHERE p.id = l.subject_id AND p.seller_id = :viewer))
                    OR (l.subject_type = 'REPORT' AND EXISTS (
                        SELECT 1 FROM market_report r
                        WHERE r.id = l.subject_id AND r.reporter_id = :viewer))
                    OR (l.subject_type = 'ACCOUNT' AND l.subject_id = :viewerId)
                )))
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAuditStore(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    public void append(OperationLog entry) {
        jdbc.getJdbcOperations()
                .update(
                        INSERT_LOG,
                        entry.actorId(),
                        utc(entry.at()),
                        entry.action().name(),
                        entry.subject().name(),
                        entry.subjectId(),
                        entry.orderId() == null ? null : entry.orderId().toString(),
                        entry.result().name(),
                        entry.reason(),
                        entry.businessResult());
    }

    @Override
    public List<OperationLog> search(AuditQuery query, Long viewer) {
        var sql = new StringBuilder("SELECT l.* FROM operation_log l WHERE 1 = 1");
        var params =
                new MapSqlParameterSource("limit", query.limit())
                        .addValue("offset", query.offset());
        if (viewer != null) {
            sql.append(VIEWER_SCOPE);
            params.addValue("viewer", viewer).addValue("viewerId", viewer.toString());
        }
        if (query.actorId() != null) {
            sql.append(" AND l.actor_id = :actor");
            params.addValue("actor", query.actorId());
        }
        if (query.action() != null) {
            sql.append(" AND l.action = :action");
            params.addValue("action", query.action().name());
        }
        if (query.fromInclusive() != null) {
            sql.append(" AND l.occurred_at_utc >= :fromTime");
            params.addValue("fromTime", utc(query.fromInclusive()));
        }
        if (query.untilExclusive() != null) {
            sql.append(" AND l.occurred_at_utc < :untilTime");
            params.addValue("untilTime", utc(query.untilExclusive()));
        }
        if (query.orderId() != null) {
            sql.append(" AND l.order_id = :orderId");
            params.addValue("orderId", query.orderId().toString());
        }
        sql.append(" ORDER BY l.occurred_at_utc DESC, l.id DESC LIMIT :limit OFFSET :offset");
        return List.copyOf(jdbc.query(sql.toString(), params, (row, index) -> read(row)));
    }

    private static OperationLog read(ResultSet row) throws SQLException {
        String orderId = row.getString("order_id");
        return new OperationLog(
                row.getObject("actor_id", Long.class),
                row.getObject("occurred_at_utc", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                Action.valueOf(row.getString("action")),
                Subject.valueOf(row.getString("subject_type")),
                row.getString("subject_id"),
                orderId == null ? null : UUID.fromString(orderId),
                Result.valueOf(row.getString("result")),
                row.getString("reason"),
                row.getBoolean("business_result"));
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
