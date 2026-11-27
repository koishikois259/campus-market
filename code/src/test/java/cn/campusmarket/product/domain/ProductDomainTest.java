package cn.campusmarket.product.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProductDomainTest {
    private static final ProductImage PHOTO = new ProductImage("book.png", "image/png", 250);

    @Test
    void incompleteDraftCannotEnterReview() {
        Product draft = Product.draft(UUID.randomUUID(), 1, ProductDetails.empty());
        assertThrows(IllegalArgumentException.class, () -> draft.submitForReview(1));
        assertEquals(Product.Status.DRAFT, draft.status());
        assertEquals(1, draft.version());
    }

    @Test
    void saleRequiresPositiveMoneyQuantityAfterSaleAndConfirmationChoice() {
        assertInvalidListing(
                terms(
                        TradeTerms.Type.SALE,
                        "0",
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.REQUIRED,
                        Set.of(),
                        Set.of()),
                1);
        assertInvalidListing(
                terms(
                        TradeTerms.Type.SALE,
                        "10.00",
                        null,
                        TradeTerms.Confirmation.REQUIRED,
                        Set.of(),
                        Set.of()),
                1);
        assertInvalidListing(
                terms(
                        TradeTerms.Type.SALE,
                        "10.00",
                        TradeTerms.AfterSale.UNSUPPORTED,
                        null,
                        Set.of(),
                        Set.of()),
                1);
        assertInvalidListing(
                terms(
                        TradeTerms.Type.SALE,
                        "10.00",
                        TradeTerms.AfterSale.UNSUPPORTED,
                        TradeTerms.Confirmation.REQUIRED,
                        Set.of(),
                        Set.of()),
                0);
        assertThrows(
                IllegalArgumentException.class,
                () -> TradeTerms.checkedPrice(new BigDecimal("0.001")));
    }

    @Test
    void skippedConfirmationRequiresCompatiblePaymentAndDelivery() {
        var invalid =
                terms(
                        TradeTerms.Type.SALE,
                        "10.00",
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.IN_PERSON),
                        Set.of(TradeTerms.Delivery.PLATFORM));
        assertInvalidListing(invalid, 2);

        var valid =
                terms(
                        TradeTerms.Type.SALE,
                        "10.00",
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE, TradeTerms.Payment.IN_PERSON),
                        Set.of(TradeTerms.Delivery.MEETUP, TradeTerms.Delivery.PLATFORM));
        draftWith(valid, 2).submitForReview(1);
        assertEquals(
                Set.of(
                        new TradeTerms.Option(
                                Optional.of(TradeTerms.Payment.ONLINE), TradeTerms.Delivery.MEETUP),
                        new TradeTerms.Option(
                                Optional.of(TradeTerms.Payment.ONLINE),
                                TradeTerms.Delivery.PLATFORM),
                        new TradeTerms.Option(
                                Optional.of(TradeTerms.Payment.IN_PERSON),
                                TradeTerms.Delivery.MEETUP)),
                valid.allowedOptions());
    }

    @Test
    void giftAllowsDeliveryOnlyAndMustHaveZeroPrice() {
        var gift =
                terms(
                        TradeTerms.Type.GIFT,
                        "0",
                        null,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(),
                        Set.of(TradeTerms.Delivery.PLATFORM));
        draftWith(gift, 1).submitForReview(1);
        assertEquals(
                Set.of(new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.PLATFORM)),
                gift.allowedOptions());
        assertInvalidListing(
                terms(
                        TradeTerms.Type.GIFT,
                        "0",
                        null,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE),
                        Set.of(TradeTerms.Delivery.PLATFORM)),
                1);
        assertInvalidListing(
                terms(
                        TradeTerms.Type.GIFT,
                        "1",
                        null,
                        TradeTerms.Confirmation.REQUIRED,
                        Set.of(),
                        Set.of()),
                1);
    }

    @Test
    void secondHandNeedsWearTextAndPhotosAndRejectsOversizedOrUnsupportedImages() {
        assertThrows(IllegalArgumentException.class, () -> new ProductImage("a", "image/gif", 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ProductImage("b", "image/jpeg", 5L * 1024 * 1024 + 1));
        new ProductImage("c", "image/jpeg", 5L * 1024 * 1024);
        assertThrows(
                IllegalArgumentException.class,
                () -> secondHand("Light wear", Collections.nCopies(10, PHOTO)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        Product.draft(UUID.randomUUID(), 1, secondHand(null, List.of(PHOTO)))
                                .submitForReview(1));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        Product.draft(UUID.randomUUID(), 1, secondHand("Light wear", List.of()))
                                .submitForReview(1));
        Product.draft(UUID.randomUUID(), 1, secondHand("Light wear", List.of(PHOTO)))
                .submitForReview(1);
    }

    @Test
    void productCannotSkipReviewOrChangeThePendingContent() {
        Product product = draftWith(sale(), 1);
        assertThrows(
                IllegalStateException.class,
                () -> product.applyReview(1, ReviewDecision.approval()));
        product.submitForReview(1);
        assertThrows(IllegalStateException.class, () -> product.revise(2, ProductDetails.empty()));
        assertThrows(IllegalArgumentException.class, () -> ReviewDecision.rejection("  "));
        product.applyReview(2, ReviewDecision.rejection("Missing details"));
        assertEquals(Product.Status.DRAFT, product.status());
        product.submitForReview(3);
        product.applyReview(4, ReviewDecision.approval());
        assertEquals(Product.Status.PUBLISHED, product.status());
    }

    private static ProductDetails secondHand(String wearNotes, List<ProductImage> images) {
        return new ProductDetails(
                "Book",
                "Read once",
                "Books",
                ProductDetails.Condition.SECOND_HAND,
                wearNotes,
                images,
                1,
                sale());
    }

    private static Product draftWith(TradeTerms terms, int quantity) {
        return Product.draft(
                UUID.randomUUID(),
                1,
                new ProductDetails(
                        "Book",
                        "New edition",
                        "Books",
                        ProductDetails.Condition.NEW_UNUSED,
                        null,
                        List.of(),
                        quantity,
                        terms));
    }

    private static void assertInvalidListing(TradeTerms terms, int quantity) {
        assertThrows(
                IllegalArgumentException.class,
                () -> draftWith(terms, quantity).submitForReview(1));
    }

    private static TradeTerms sale() {
        return terms(
                TradeTerms.Type.SALE,
                "10.00",
                TradeTerms.AfterSale.UNSUPPORTED,
                TradeTerms.Confirmation.REQUIRED,
                Set.of(),
                Set.of());
    }

    private static TradeTerms terms(
            TradeTerms.Type type,
            String price,
            TradeTerms.AfterSale afterSale,
            TradeTerms.Confirmation confirmation,
            Set<TradeTerms.Payment> payments,
            Set<TradeTerms.Delivery> deliveries) {
        return new TradeTerms(
                type, new BigDecimal(price), afterSale, confirmation, payments, deliveries);
    }
}
