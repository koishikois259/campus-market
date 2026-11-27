package cn.campusmarket.product.domain;

import java.util.Locale;

/** Metadata of an already validated image; the product does not contain the file bytes. */
public record ProductImage(String storageKey, String contentType, long sizeBytes) {
    private static final long MAX_BYTES = 5L * 1024 * 1024;

    public ProductImage {
        if (storageKey == null || storageKey.isBlank() || storageKey.length() > 255) {
            throw new IllegalArgumentException(
                    "An image storage key is required (max 255 characters)");
        }
        if (contentType == null) {
            throw new IllegalArgumentException("Image format is required");
        }
        contentType = contentType.strip().toLowerCase(Locale.ROOT);
        if (!contentType.equals("image/jpeg") && !contentType.equals("image/png")) {
            throw new IllegalArgumentException("Only JPEG and PNG images are supported");
        }
        if (sizeBytes <= 0 || sizeBytes > MAX_BYTES) {
            throw new IllegalArgumentException("Image size must be between 1 byte and 5 MiB");
        }
    }
}
