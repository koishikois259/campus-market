package cn.campusmarket.aftersale.domain;

import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.product.domain.TradeTerms;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

public final class ReturnEligibility {
    private static final Duration APPLICATION_WINDOW = Duration.ofHours(168);

    private ReturnEligibility() {}

    public static BigDecimal refundAmount(
            MarketOrder order, int quantity, long reservedQuantity, Instant now) {
        Instant received = order.progress().receivedAt();
        if (received == null
                || order.status() == MarketOrder.Status.CANCELLED
                || order.isGift()
                || order.snapshot().terms().afterSale() != TradeTerms.AfterSale.SUPPORTED) {
            throw new IllegalStateException("This order is not eligible for a return");
        }
        if (now.isBefore(received) || now.isAfter(received.plus(APPLICATION_WINDOW))) {
            throw new IllegalStateException("The 168-hour return window has closed");
        }
        if (quantity < 1 || quantity > order.snapshot().quantity() - reservedQuantity) {
            throw new IllegalArgumentException(
                    "Return quantity exceeds the remaining order quantity");
        }
        return order.snapshot().terms().unitPrice().multiply(BigDecimal.valueOf(quantity));
    }
}
