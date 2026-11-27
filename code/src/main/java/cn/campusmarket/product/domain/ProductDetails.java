package cn.campusmarket.product.domain;

import java.util.List;

/** Immutable listing content. Missing fields are allowed until submission. */
public record ProductDetails(
        String title,
        String description,
        String category,
        Condition condition,
        String wearNotes,
        List<ProductImage> images,
        Integer availableQuantity,
        TradeTerms terms) {

    public ProductDetails {
        title = optionalText(title, 100, "Title");
        description = optionalText(description, 2_000, "Description");
        category = optionalText(category, 60, "Category");
        wearNotes = optionalText(wearNotes, 500, "Wear notes");
        images = images == null ? List.of() : List.copyOf(images);
        if (images.size() > 9) {
            throw new IllegalArgumentException("At most nine images are allowed");
        }
        if (availableQuantity != null && availableQuantity < 0) {
            throw new IllegalArgumentException("Available quantity cannot be negative");
        }
        terms = terms == null ? TradeTerms.empty() : terms;
    }

    public static ProductDetails empty() {
        return new ProductDetails(
                null, null, null, null, null, List.of(), null, TradeTerms.empty());
    }

    void requirePublishable() {
        if (title == null || description == null || category == null || condition == null) {
            throw new IllegalArgumentException(
                    "Title, description, category and condition are required");
        }
        if (availableQuantity == null || availableQuantity == 0) {
            throw new IllegalArgumentException(
                    "Available quantity must be positive when submitting");
        }
        if (condition == Condition.SECOND_HAND && (wearNotes == null || images.isEmpty())) {
            throw new IllegalArgumentException(
                    "Second-hand items need wear notes and at least one image");
        }
        terms.requirePublishable();
    }

    private static String optionalText(String text, int maxLength, String field) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > maxLength) {
            throw new IllegalArgumentException(field + " exceeds " + maxLength + " characters");
        }
        return trimmed;
    }

    public enum Condition {
        NEW_UNUSED,
        SECOND_HAND
    }
}
