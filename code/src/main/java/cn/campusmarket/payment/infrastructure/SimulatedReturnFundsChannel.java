package cn.campusmarket.payment.infrastructure;

import cn.campusmarket.payment.application.PaymentChannel;
import cn.campusmarket.payment.application.ReturnFundsChannel;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class SimulatedReturnFundsChannel implements ReturnFundsChannel {
    private final JdbcTemplate jdbc;

    public SimulatedReturnFundsChannel(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public BigDecimal totalRefunded(UUID orderId) {
        return jdbc.queryForObject(
                """
                SELECT COALESCE(SUM(amount), 0) FROM simulated_return_fund_effect
                WHERE order_id = ? AND operation = 'REFUND'
                """,
                BigDecimal.class,
                orderId.toString());
    }

    @Override
    public boolean recorded(UUID orderId, UUID requestId, Operation operation) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS (
                            SELECT 1 FROM simulated_return_fund_effect
                            WHERE order_id = ? AND request_id = ? AND operation = ?
                        )
                        """,
                        Boolean.class,
                        orderId.toString(),
                        requestId.toString(),
                        operation.name()));
    }

    @Override
    public PaymentChannel.Result execute(
            UUID orderId, UUID requestId, Operation operation, BigDecimal amount) {
        jdbc.update(
                """
                INSERT INTO simulated_return_fund_effect (order_id, request_id, operation, amount)
                VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE operation = operation
                """,
                orderId.toString(),
                requestId.toString(),
                operation.name(),
                amount);
        return PaymentChannel.Result.SUCCEEDED;
    }
}
