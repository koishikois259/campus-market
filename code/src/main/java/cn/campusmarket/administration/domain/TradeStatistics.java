package cn.campusmarket.administration.domain;

import java.math.BigDecimal;

/** Immutable totals in the original order's sale and gift categories. */
public record TradeStatistics(
        long soldQuantity,
        BigDecimal saleAmount,
        long returnedQuantity,
        BigDecimal refundAmount,
        long giftQuantity) {
    public long netSoldQuantity() {
        return soldQuantity - returnedQuantity;
    }

    public BigDecimal netSaleAmount() {
        return saleAmount.subtract(refundAmount);
    }
}
