package cn.campusmarket.product.application;

import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.TradeTerms;
import java.math.BigDecimal;

/** All nonempty filters must match; the default status is public listings. */
public record ProductQuery(
        String keyword,
        String category,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        Product.Status status,
        TradeTerms.Type tradeType,
        int limit,
        int offset) {
    public ProductQuery {
        keyword = filterText(keyword, 100);
        category = filterText(category, 60);
        minPrice = TradeTerms.checkedPrice(minPrice);
        maxPrice = TradeTerms.checkedPrice(maxPrice);
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
            throw new IllegalArgumentException("Minimum price cannot exceed maximum price");
        }
        status = status == null ? Product.Status.PUBLISHED : status;
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException(
                    "Limit must be 1 to 100 and offset cannot be negative");
        }
    }

    private static String filterText(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.strip();
        if (text.codePointCount(0, text.length()) > maxLength) {
            throw new IllegalArgumentException("Search text is too long");
        }
        return text;
    }
}
