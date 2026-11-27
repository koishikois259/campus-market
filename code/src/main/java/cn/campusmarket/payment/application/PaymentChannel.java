package cn.campusmarket.payment.application;

import java.math.BigDecimal;
import java.util.UUID;

/** Simulation boundary. Each order and operation is an idempotency key. */
public interface PaymentChannel {
    enum Operation {
        CAPTURE,
        SETTLE,
        REFUND
    }

    enum Result {
        SUCCEEDED,
        FAILED
    }

    Result execute(UUID orderId, Operation operation, BigDecimal amount);
}
