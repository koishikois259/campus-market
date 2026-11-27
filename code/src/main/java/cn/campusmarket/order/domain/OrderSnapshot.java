package cn.campusmarket.order.domain;

import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.TradeTerms;
import java.math.BigDecimal;
import java.util.Objects;

public record OrderSnapshot(
        String title,
        long productVersion,
        int quantity,
        TradeTerms terms,
        TradeTerms.Option selection) {
    public OrderSnapshot {
        Objects.requireNonNull(title);
        Objects.requireNonNull(terms);
        if (quantity < 1) {
            throw new IllegalArgumentException("Order quantity must be positive");
        }
        if (terms.confirmation() == TradeTerms.Confirmation.SKIPPED) {
            if (selection == null || !terms.allowedOptions().contains(selection)) {
                throw new IllegalArgumentException(
                        "Select a supported payment and delivery option");
            }
        } else if (selection != null) {
            throw new IllegalArgumentException(
                    "This order negotiates its option after seller acceptance");
        }
    }

    public static OrderSnapshot capture(
            Product product, int quantity, TradeTerms.Option selection) {
        return new OrderSnapshot(
                product.details().title(),
                product.version(),
                quantity,
                product.details().terms(),
                selection);
    }

    public BigDecimal total() {
        return terms.unitPrice().multiply(BigDecimal.valueOf(quantity));
    }
}
