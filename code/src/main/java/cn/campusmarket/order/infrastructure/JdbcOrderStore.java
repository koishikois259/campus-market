package cn.campusmarket.order.infrastructure;

import cn.campusmarket.order.application.OrderStore;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.order.domain.OrderSnapshot;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
public class JdbcOrderStore implements OrderStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcOrderStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void insert(MarketOrder order) {
        var id = order.identity();
        jdbc.update(
                """
                INSERT INTO market_order
                (id, product_id, buyer_id, seller_id, request_id, reserved_at_utc,
                 snapshot, progress, status, deadline_utc)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id.id().toString(),
                id.productId().toString(),
                id.buyerId(),
                id.sellerId(),
                id.requestId().toString(),
                utc(id.reservedAt()),
                encode(order.snapshot()),
                encode(order.progress()),
                order.status().name(),
                utc(deadline(order)));
    }

    @Override
    public void save(MarketOrder order) {
        jdbc.update(
                "UPDATE market_order SET progress = ?, status = ?, deadline_utc = ? WHERE id = ?",
                encode(order.progress()),
                order.status().name(),
                utc(deadline(order)),
                order.identity().id().toString());
    }

    @Override
    public Optional<MarketOrder> find(UUID orderId) {
        return one("SELECT * FROM market_order WHERE id = ?", orderId.toString());
    }

    @Override
    public Optional<MarketOrder> lock(UUID orderId) {
        return one("SELECT * FROM market_order WHERE id = ? FOR UPDATE", orderId.toString());
    }

    @Override
    public Optional<MarketOrder> findRequest(long buyerId, UUID requestId) {
        return one(
                "SELECT * FROM market_order WHERE buyer_id = ? AND request_id = ?",
                buyerId,
                requestId.toString());
    }

    @Override
    public List<MarketOrder> history(long participantId, int limit, int offset) {
        return jdbc.query(
                """
                SELECT * FROM market_order WHERE buyer_id = ? OR seller_id = ?
                ORDER BY reserved_at_utc DESC, id DESC LIMIT ? OFFSET ?
                """,
                (row, index) -> read(row),
                participantId,
                participantId,
                limit,
                offset);
    }

    @Override
    public List<UUID> due(Instant now, int limit) {
        return jdbc.query(
                """
                SELECT id FROM market_order WHERE deadline_utc <= ?
                ORDER BY deadline_utc, id LIMIT ?
                """,
                (row, index) -> UUID.fromString(row.getString("id")),
                utc(now),
                limit);
    }

    private Optional<MarketOrder> one(String sql, Object... args) {
        return jdbc.query(
                sql, rows -> rows.next() ? Optional.of(read(rows)) : Optional.empty(), args);
    }

    private MarketOrder read(ResultSet row) throws SQLException {
        var identity =
                new MarketOrder.Identity(
                        UUID.fromString(row.getString("id")),
                        UUID.fromString(row.getString("product_id")),
                        row.getLong("buyer_id"),
                        row.getLong("seller_id"),
                        UUID.fromString(row.getString("request_id")),
                        row.getObject("reserved_at_utc", LocalDateTime.class)
                                .toInstant(ZoneOffset.UTC));
        return new MarketOrder(
                identity,
                decode(row.getString("snapshot"), OrderSnapshot.class),
                decode(row.getString("progress"), MarketOrder.Progress.class));
    }

    private static Instant deadline(MarketOrder order) {
        return switch (order.status()) {
            case AWAITING_SELLER -> order.acceptanceDeadline();
            case AWAITING_PAYMENT -> order.paymentDeadline();
            default -> null;
        };
    }

    private static LocalDateTime utc(Instant time) {
        return time == null ? null : LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not save order data", failure);
        }
    }

    private <T> T decode(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not restore order data", failure);
        }
    }
}
