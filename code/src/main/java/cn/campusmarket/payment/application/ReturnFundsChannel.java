package cn.campusmarket.payment.application;

import java.math.BigDecimal;
import java.util.UUID;

/** Simulation operations keyed by the original order, return request, and operation. */
public interface ReturnFundsChannel {
    enum Operation {
        SELLER_RETURN,
        REFUND
    }

    BigDecimal totalRefunded(UUID orderId);

    boolean recorded(UUID orderId, UUID requestId, Operation operation);

    PaymentChannel.Result execute(
            UUID orderId, UUID requestId, Operation operation, BigDecimal amount);
}
