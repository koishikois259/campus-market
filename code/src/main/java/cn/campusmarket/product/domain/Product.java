package cn.campusmarket.product.domain;

import java.util.Objects;
import java.util.UUID;

/** Aggregate for a listing: state changes are possible only through named business actions. */
public final class Product {
    private final UUID id;
    private final long sellerId;
    private int activeTradeCount;
    private Integer relistRemainingLimit;
    private long version;
    private Status status;
    private ProductDetails details;

    private Product(
            UUID id,
            long sellerId,
            long version,
            Status status,
            ProductDetails details,
            int activeTradeCount,
            Integer relistRemainingLimit) {
        this.id = Objects.requireNonNull(id, "Product ID is required");
        this.sellerId = sellerId;
        this.version = version;
        this.status = Objects.requireNonNull(status, "Product status is required");
        this.details = Objects.requireNonNull(details, "Product details are required");
        this.activeTradeCount = activeTradeCount;
        this.relistRemainingLimit = relistRemainingLimit;
    }

    public static Product draft(UUID id, long sellerId, ProductDetails details) {
        return new Product(id, sellerId, 1, Status.DRAFT, details, 0, null);
    }

    public static Product returnedDraft(UUID id, long sellerId, ProductDetails details) {
        if (details.availableQuantity() == null || details.availableQuantity() <= 0) {
            throw new IllegalArgumentException("A positive returned quantity is required");
        }
        return new Product(id, sellerId, 1, Status.DRAFT, details, 0, details.availableQuantity());
    }

    /** Reconstitutes a stored row, including active trades read under the same product lock. */
    public static Product restore(
            UUID id,
            long sellerId,
            long version,
            Status status,
            ProductDetails details,
            int activeTradeCount,
            Integer relistRemainingLimit) {
        if (version < 1 || activeTradeCount < 0) {
            throw new IllegalArgumentException("Invalid stored product");
        }
        return new Product(
                id, sellerId, version, status, details, activeTradeCount, relistRemainingLimit);
    }

    public void revise(long expectedVersion, ProductDetails replacement) {
        requireCurrentVersion(expectedVersion);
        if (status == Status.PENDING_REVIEW) {
            throw new IllegalStateException("A product under review cannot be edited");
        }
        requireNoActiveTrades();
        Objects.requireNonNull(replacement, "Product details are required");
        if (relistRemainingLimit != null
                && replacement.availableQuantity() != null
                && replacement.availableQuantity() > relistRemainingLimit) {
            throw new IllegalArgumentException("Quantity exceeds the remaining returned units");
        }
        details = replacement;
        changeStatus(Status.DRAFT);
    }

    public void submitForReview(long expectedVersion) {
        requireCurrentVersion(expectedVersion);
        if (status != Status.DRAFT && status != Status.WITHDRAWN) {
            throw new IllegalStateException("Only drafts and withdrawn products may be submitted");
        }
        requireNoActiveTrades();
        details.requirePublishable();
        changeStatus(Status.PENDING_REVIEW);
    }

    public void applyReview(long expectedVersion, ReviewDecision decision) {
        requireCurrentVersion(expectedVersion);
        if (status != Status.PENDING_REVIEW) {
            throw new IllegalStateException("Only a pending product may be reviewed");
        }
        changeStatus(
                decision.outcome() == ReviewDecision.Outcome.APPROVED
                        ? Status.PUBLISHED
                        : Status.DRAFT);
    }

    public void withdraw(long expectedVersion) {
        requireCurrentVersion(expectedVersion);
        if (status != Status.PUBLISHED) {
            throw new IllegalStateException("Only a published product may be withdrawn");
        }
        requireNoActiveTrades();
        changeStatus(Status.WITHDRAWN);
    }

    public void reserve(long expectedVersion, int quantity) {
        requireCurrentVersion(expectedVersion);
        if (status != Status.PUBLISHED || quantity <= 0 || quantity > details.availableQuantity()) {
            throw new IllegalStateException("Product is unavailable for this reservation");
        }
        changeInventory(-quantity, Math.incrementExact(activeTradeCount));
    }

    /** Releases the hold. Goods that left the seller require separate approval to relist. */
    public void closeTrade(int quantity, boolean returnToAvailableStock) {
        if (activeTradeCount == 0 || quantity <= 0) {
            throw new IllegalStateException("No active trade to close");
        }
        changeInventory(returnToAvailableStock ? quantity : 0, activeTradeCount - 1);
    }

    private void changeInventory(int delta, int tradeCount) {
        details =
                new ProductDetails(
                        details.title(),
                        details.description(),
                        details.category(),
                        details.condition(),
                        details.wearNotes(),
                        details.images(),
                        Math.addExact(details.availableQuantity(), delta),
                        details.terms());
        activeTradeCount = tradeCount;
        if (relistRemainingLimit != null) {
            relistRemainingLimit = Math.addExact(relistRemainingLimit, delta);
        }
    }

    private void requireCurrentVersion(long expectedVersion) {
        if (version != expectedVersion) {
            throw new IllegalStateException("Product version has changed; reload before editing");
        }
    }

    private void requireNoActiveTrades() {
        if (activeTradeCount > 0) {
            throw new IllegalStateException("Product has active reservations or orders");
        }
    }

    private void changeStatus(Status nextStatus) {
        status = nextStatus;
        version++;
    }

    public UUID id() {
        return id;
    }

    public long sellerId() {
        return sellerId;
    }

    public long version() {
        return version;
    }

    public Status status() {
        return status;
    }

    public ProductDetails details() {
        return details;
    }

    public int activeTradeCount() {
        return activeTradeCount;
    }

    public Integer relistRemainingLimit() {
        return relistRemainingLimit;
    }

    public enum Status {
        DRAFT,
        PENDING_REVIEW,
        PUBLISHED,
        WITHDRAWN
    }
}
