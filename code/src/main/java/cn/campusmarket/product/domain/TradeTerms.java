package cn.campusmarket.product.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Seller's declaration. Incomplete terms can be saved in a draft. */
public record TradeTerms(
        Type type,
        BigDecimal unitPrice,
        AfterSale afterSale,
        Confirmation confirmation,
        Set<Payment> payments,
        Set<Delivery> deliveries,
        Acceptance acceptance) {

    private static final BigDecimal MAX_PRICE = new BigDecimal("9999999999.99");

    public TradeTerms {
        unitPrice = checkedPrice(unitPrice);
        payments = copySet(payments, "Payment");
        deliveries = copySet(deliveries, "Delivery");
        // Persisted order snapshots created before V12 have no acceptance field.
        acceptance = acceptance == null ? Acceptance.REQUIRED : acceptance;
        if (acceptance == Acceptance.SKIPPED && confirmation != Confirmation.SKIPPED) {
            throw new IllegalArgumentException(
                    "Skipping acceptance requires skipping confirmation");
        }
    }

    public TradeTerms(
            Type type,
            BigDecimal unitPrice,
            AfterSale afterSale,
            Confirmation confirmation,
            Set<Payment> payments,
            Set<Delivery> deliveries) {
        this(type, unitPrice, afterSale, confirmation, payments, deliveries, Acceptance.REQUIRED);
    }

    private static <T> Set<T> copySet(Set<T> values, String field) {
        if (values == null) {
            return Set.of();
        }
        for (T item : values) {
            if (item == null) {
                throw new IllegalArgumentException(field + " options cannot contain null");
            }
        }
        return Set.copyOf(values);
    }

    public static TradeTerms empty() {
        return new TradeTerms(null, null, null, null, Set.of(), Set.of());
    }

    public static BigDecimal checkedPrice(BigDecimal price) {
        if (price == null) {
            return null;
        }
        if (price.signum() < 0 || price.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("Price is outside the supported range");
        }
        try {
            return price.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException invalidScale) {
            throw new IllegalArgumentException("Price may have at most two decimal places");
        }
    }

    void requirePublishable() {
        requireCompleteDeclaration();
        requireTermsForTradeType();
        requireOptionsForConfirmationMode();
    }

    private void requireCompleteDeclaration() {
        if (type == null || confirmation == null || unitPrice == null) {
            throw new IllegalArgumentException(
                    "Trade type, confirmation mode and price are required");
        }
    }

    private void requireTermsForTradeType() {
        if (type == Type.SALE && (unitPrice.signum() == 0 || afterSale == null)) {
            throw new IllegalArgumentException(
                    "A sale needs a positive price and an after-sale choice");
        }
        if (type == Type.GIFT
                && (unitPrice.signum() != 0 || !payments.isEmpty() || afterSale != null)) {
            throw new IllegalArgumentException(
                    "A gift has zero price and no payment or refund terms");
        }
    }

    private void requireOptionsForConfirmationMode() {
        if (confirmation == Confirmation.REQUIRED
                && (!payments.isEmpty() || !deliveries.isEmpty())) {
            throw new IllegalArgumentException(
                    "Fixed options apply only when confirmation is skipped");
        }
        if (confirmation == Confirmation.SKIPPED && allowedOptions().isEmpty()) {
            throw new IllegalArgumentException("At least one compatible trade option is required");
        }
    }

    /** The combinations a buyer can choose at reservation time in skipped-confirmation mode. */
    public Set<Option> allowedOptions() {
        if (confirmation != Confirmation.SKIPPED || type == null) {
            return Set.of();
        }
        var options = new HashSet<Option>();
        for (Delivery delivery : deliveries) {
            if (type == Type.GIFT) {
                options.add(new Option(Optional.empty(), delivery));
            } else {
                for (Payment payment : payments) {
                    if (supportsOption(type, new Option(Optional.of(payment), delivery))) {
                        options.add(new Option(Optional.of(payment), delivery));
                    }
                }
            }
        }
        return Set.copyOf(options);
    }

    public static boolean supportsOption(Type type, Option option) {
        return switch (type) {
            case GIFT -> option.payment().isEmpty();
            case SALE ->
                    option.payment()
                            .filter(
                                    payment ->
                                            payment == Payment.ONLINE
                                                    || option.delivery() == Delivery.MEETUP)
                            .isPresent();
        };
    }

    public enum Type {
        SALE,
        GIFT
    }

    public enum AfterSale {
        SUPPORTED,
        UNSUPPORTED
    }

    public enum Confirmation {
        REQUIRED,
        SKIPPED
    }

    public enum Acceptance {
        REQUIRED,
        SKIPPED
    }

    public enum Payment {
        ONLINE,
        IN_PERSON
    }

    public enum Delivery {
        MEETUP,
        PLATFORM
    }

    public record Option(Optional<Payment> payment, Delivery delivery) {
        public Option {
            Objects.requireNonNull(payment, "Payment choice is required");
            Objects.requireNonNull(delivery, "Delivery choice is required");
        }
    }
}
