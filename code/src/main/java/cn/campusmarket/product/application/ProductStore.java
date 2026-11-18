package cn.campusmarket.product.application;

import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

public interface ProductStore {
    void insert(Product draft);

    Optional<Product> find(UUID id);

    /** Mutations read the product and active-trade count under the same row lock. */
    Optional<Product> findForUpdate(UUID id);

    void update(Product product, long previousVersion);

    void appendReview(
            UUID productId, long reviewedVersion, long reviewerId, ReviewDecision decision);

    List<ReviewEntry> reviewHistory(UUID productId);

    List<Listing> search(ProductQuery query, OptionalLong sellerScope);

    record ReviewEntry(
            long reviewedVersion, long reviewerId, ReviewDecision decision, Instant at) {}

    record Listing(
            UUID id,
            long sellerId,
            long version,
            String title,
            String category,
            Product.Status status,
            TradeTerms.Type tradeType,
            BigDecimal unitPrice,
            Integer availableQuantity) {}
}
