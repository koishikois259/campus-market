package cn.campusmarket.payment.infrastructure;

import cn.campusmarket.payment.application.PaymentChannel;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The simulator persists effects in the same database transaction as the order. */
@Component
public class SimulatedPaymentChannel implements PaymentChannel {
    private final JdbcTemplate jdbc;

    public SimulatedPaymentChannel(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Result execute(UUID orderId, Operation operation, BigDecimal amount) {
        jdbc.update(
                """
                INSERT INTO simulated_fund_effect (order_id, operation, amount) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE operation = operation
                """,
                orderId.toString(),
                operation.name(),
                amount);
        return Result.SUCCEEDED;
    }
}
