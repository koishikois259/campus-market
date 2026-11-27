package cn.campusmarket.administration.infrastructure;

import cn.campusmarket.administration.application.TradeStatisticsStore;
import cn.campusmarket.administration.domain.TradeStatistics;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTradeStatisticsStore implements TradeStatisticsStore {
    private static final String SELECT_TOTALS =
            """
            WITH completed AS (
                SELECT o.id, item.trade_type, item.quantity, item.unit_price,
                    CAST(REPLACE(REPLACE(o.progress->>'$.closedAt', 'T', ' '), 'Z', '')
                        AS DATETIME(6)) AS completed_at
                FROM market_order o
                JOIN JSON_TABLE(o.snapshot, '$' COLUMNS (
                    trade_type VARCHAR(8) PATH '$.terms.type',
                    quantity INT PATH '$.quantity',
                    unit_price DECIMAL(14, 2) PATH '$.terms.unitPrice'
                )) AS item
                WHERE o.status = 'COMPLETED' AND (? IS NULL OR o.seller_id = ?)
            ), refunds AS (
                SELECT order_id, SUM(quantity) AS quantity, SUM(amount) AS amount
                FROM after_sale_request WHERE status = 'REFUNDED' GROUP BY order_id
            )
            SELECT
                COALESCE(SUM(CASE WHEN c.trade_type = 'SALE' THEN c.quantity END), 0) AS sold,
                COALESCE(SUM(CASE WHEN c.trade_type = 'SALE'
                    THEN c.quantity * c.unit_price END), 0.00) AS sales,
                COALESCE(SUM(CASE WHEN c.trade_type = 'SALE' THEN r.quantity END), 0) AS returned,
                COALESCE(SUM(CASE WHEN c.trade_type = 'SALE' THEN r.amount END), 0.00) AS refunded,
                COALESCE(SUM(CASE WHEN c.trade_type = 'GIFT' THEN c.quantity END), 0) AS gifts
            FROM completed c LEFT JOIN refunds r ON r.order_id = c.id
            WHERE (? IS NULL OR c.completed_at >= ?) AND (? IS NULL OR c.completed_at < ?)
            """;
    private final JdbcTemplate jdbc;

    public JdbcTradeStatisticsStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public TradeStatistics completedTrades(Long sellerId, Instant from, Instant until) {
        LocalDateTime start = utc(from);
        LocalDateTime end = utc(until);
        return jdbc.queryForObject(
                SELECT_TOTALS,
                (row, index) ->
                        new TradeStatistics(
                                row.getLong("sold"),
                                row.getBigDecimal("sales"),
                                row.getLong("returned"),
                                row.getBigDecimal("refunded"),
                                row.getLong("gifts")),
                sellerId,
                sellerId,
                start,
                start,
                end,
                end);
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
