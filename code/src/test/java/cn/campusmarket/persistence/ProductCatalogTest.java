package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.product.application.ProductCatalog;
import cn.campusmarket.product.application.ProductQuery;
import cn.campusmarket.product.application.ProductService;
import cn.campusmarket.product.application.ProductStore;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ProductImage;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(
        named = "CAMPUS_MARKET_TEST_DB_URL",
        matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_test")
class ProductCatalogTest {
    private final List<Long> accountIds = new ArrayList<>();
    private final List<UUID> productIds = new ArrayList<>();
    private ConfigurableApplicationContext app;
    private JdbcTemplate jdbc;
    private ProductService commands;
    private ProductCatalog catalog;
    private long seller;
    private long buyer;
    private long admin;

    @BeforeEach
    void startApplication() {
        app =
                new SpringApplicationBuilder(CampusMarketApplication.class)
                        .web(WebApplicationType.NONE)
                        .run(
                                "--spring.datasource.url="
                                        + System.getenv("CAMPUS_MARKET_TEST_DB_URL"),
                                "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
                                "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}");
        jdbc = app.getBean(JdbcTemplate.class);
        commands = app.getBean(ProductService.class);
        catalog = app.getBean(ProductCatalog.class);
        seller = createAccount();
        buyer = createAccount();
        admin = createAccount();
        jdbc.update("INSERT INTO market_user_role (user_id, role_name) VALUES (?, 'ADMIN')", admin);
    }

    @AfterEach
    void cleanUp() {
        if (app != null) {
            try {
                for (UUID id : productIds) {
                    jdbc.update(
                            "DELETE FROM market_product_review WHERE product_id = ?",
                            id.toString());
                    jdbc.update("DELETE FROM market_product WHERE id = ?", id.toString());
                }
                for (long id : accountIds) {
                    jdbc.update("DELETE FROM market_user WHERE id = ?", id);
                }
            } finally {
                app.close();
            }
        }
    }

    @Test
    void savesIncompleteDraftAndKeepsRejectionHistoryAcrossResubmission() {
        Product draft = createDraft(seller, ProductDetails.empty());
        assertEquals(
                ProductDetails.empty(),
                catalog.find(OptionalLong.of(seller), draft.id()).orElseThrow().details());
        assertThrows(
                IllegalArgumentException.class,
                () -> commands.submitForReview(seller, draft.id(), draft.version()));

        var initial = sale("Book", "Books", "20");
        var revised = commands.revise(seller, draft.id(), draft.version(), initial);
        var pending = commands.submitForReview(seller, draft.id(), revised.version());
        assertThrows(
                SecurityException.class,
                () ->
                        commands.review(
                                seller, draft.id(), pending.version(), ReviewDecision.approval()));
        assertTrue(catalog.find(OptionalLong.empty(), draft.id()).isEmpty());
        assertEquals(
                Product.Status.PENDING_REVIEW,
                catalog.find(OptionalLong.of(admin), draft.id()).orElseThrow().status());

        var rejection = ReviewDecision.rejection("Explain the wear on the cover");
        var rejected = commands.review(admin, draft.id(), pending.version(), rejection);
        assertEquals(Product.Status.DRAFT, rejected.status());
        var corrected =
                new ProductDetails(
                        "Book",
                        "Used last term",
                        "Books",
                        ProductDetails.Condition.SECOND_HAND,
                        "Small scratch on cover",
                        List.of(new ProductImage("cover.png", "image/png", 100)),
                        2,
                        initial.terms());
        var edited = commands.revise(seller, draft.id(), rejected.version(), corrected);
        var approved = approve(seller, edited);
        assertEquals(Product.Status.PUBLISHED, approved.status());
        assertEquals(
                corrected, catalog.find(OptionalLong.empty(), draft.id()).orElseThrow().details());
        var decisions =
                catalog.reviewHistory(seller, draft.id()).stream()
                        .map(ProductStore.ReviewEntry::decision)
                        .toList();
        assertEquals(List.of(rejection, ReviewDecision.approval()), decisions);
        assertThrows(SecurityException.class, () -> catalog.reviewHistory(buyer, draft.id()));
    }

    @Test
    void rejectsForeignStaleAndActiveTradeChangesAndRequiresReapprovalAfterEditing() {
        var published = approve(seller, createDraft(seller, sale("Bag", "Other", "30")));
        var change = sale("Bag", "Other", "35");
        assertThrows(
                SecurityException.class,
                () -> commands.revise(buyer, published.id(), published.version(), change));
        assertThrows(
                SecurityException.class,
                () -> commands.withdraw(admin, published.id(), published.version()));

        setActiveTradeCount(published.id(), 1);
        assertThrows(
                IllegalStateException.class,
                () -> commands.revise(seller, published.id(), published.version(), change));
        assertThrows(
                IllegalStateException.class,
                () -> commands.withdraw(seller, published.id(), published.version()));
        assertEquals(
                published.version(),
                catalog.find(OptionalLong.empty(), published.id()).orElseThrow().version());

        setActiveTradeCount(published.id(), 0);
        var edited = commands.revise(seller, published.id(), published.version(), change);
        assertEquals(Product.Status.DRAFT, edited.status());
        assertTrue(catalog.find(OptionalLong.empty(), published.id()).isEmpty());
        assertThrows(
                IllegalStateException.class,
                () -> commands.submitForReview(seller, published.id(), published.version()));

        var republished = approve(seller, edited);
        assertEquals(
                new BigDecimal("35.00"),
                catalog.find(OptionalLong.empty(), republished.id())
                        .orElseThrow()
                        .details()
                        .terms()
                        .unitPrice());
        var withdrawn = commands.withdraw(seller, republished.id(), republished.version());
        assertEquals(Product.Status.WITHDRAWN, withdrawn.status());
        assertTrue(catalog.find(OptionalLong.empty(), withdrawn.id()).isEmpty());
        assertEquals(Product.Status.PUBLISHED, approve(seller, withdrawn).status());
    }

    @Test
    void combinesFiltersAndEscapesWildcardsWithoutRevealingOtherDrafts() {
        String tag = UUID.randomUUID().toString();
        String keyword = tag + "%";
        String category = "Books-" + tag;
        final var target =
                approve(seller, createDraft(seller, sale(keyword + " book", category, "10")));
        approve(seller, createDraft(seller, sale(keyword + " costly", category, "40")));
        approve(seller, createDraft(seller, sale(keyword + " wrong category", "Other", "10")));
        approve(seller, createDraft(seller, sale(tag + " wildcard impostor", category, "10")));
        approve(seller, createDraft(seller, gift(keyword + " gift", category)));
        final var ownDraft = createDraft(seller, sale(keyword + " my draft", category, "10"));
        final var otherDraft = createDraft(buyer, sale(keyword + " another draft", category, "10"));

        var query =
                new ProductQuery(
                        keyword,
                        category,
                        BigDecimal.ZERO,
                        new BigDecimal("15"),
                        null,
                        TradeTerms.Type.SALE,
                        20,
                        0);
        var matches = catalog.search(OptionalLong.empty(), query);
        assertEquals(List.of(target.id()), matches.stream().map(ProductStore.Listing::id).toList());
        assertEquals(2, matches.get(0).availableQuantity());
        assertEquals(Product.Status.PUBLISHED, matches.get(0).status());
        assertTrue(
                catalog.search(
                                OptionalLong.empty(),
                                new ProductQuery(
                                        keyword,
                                        category,
                                        new BigDecimal("90"),
                                        null,
                                        null,
                                        null,
                                        20,
                                        0))
                        .isEmpty());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ProductQuery(
                                keyword,
                                category,
                                BigDecimal.TEN,
                                BigDecimal.ZERO,
                                null,
                                null,
                                20,
                                0));

        var drafts =
                new ProductQuery(keyword, category, null, null, Product.Status.DRAFT, null, 20, 0);
        assertTrue(catalog.search(OptionalLong.empty(), drafts).isEmpty());
        assertTrue(catalog.find(OptionalLong.of(seller), otherDraft.id()).isEmpty());
        assertEquals(
                List.of(ownDraft.id()),
                catalog.search(OptionalLong.of(seller), drafts).stream()
                        .map(ProductStore.Listing::id)
                        .toList());
        assertEquals(
                Set.of(ownDraft.id(), otherDraft.id()),
                Set.copyOf(
                        catalog.search(OptionalLong.of(admin), drafts).stream()
                                .map(ProductStore.Listing::id)
                                .toList()));
    }

    private long createAccount() {
        String email = UUID.randomUUID() + "@example.edu";
        jdbc.update(
                "INSERT INTO market_user (email, email_verified_at) VALUES (?,"
                        + " CURRENT_TIMESTAMP(6))",
                email);
        long id =
                jdbc.queryForObject(
                        "SELECT id FROM market_user WHERE email = ?", Long.class, email);
        accountIds.add(id);
        return id;
    }

    private Product createDraft(long owner, ProductDetails details) {
        Product draft = commands.createDraft(owner, details);
        productIds.add(draft.id());
        return draft;
    }

    private Product approve(long owner, Product draft) {
        var pending = commands.submitForReview(owner, draft.id(), draft.version());
        return commands.review(admin, pending.id(), pending.version(), ReviewDecision.approval());
    }

    private void setActiveTradeCount(UUID id, int count) {
        jdbc.update(
                "UPDATE market_product SET active_trade_count = ? WHERE id = ?",
                count,
                id.toString());
    }

    private static ProductDetails sale(String title, String category, String price) {
        return new ProductDetails(
                title,
                "New item",
                category,
                ProductDetails.Condition.NEW_UNUSED,
                null,
                List.of(),
                2,
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        new BigDecimal(price),
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE),
                        Set.of(TradeTerms.Delivery.PLATFORM)));
    }

    private static ProductDetails gift(String title, String category) {
        return new ProductDetails(
                title,
                "New gift",
                category,
                ProductDetails.Condition.NEW_UNUSED,
                null,
                List.of(),
                1,
                new TradeTerms(
                        TradeTerms.Type.GIFT,
                        BigDecimal.ZERO,
                        null,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(),
                        Set.of(TradeTerms.Delivery.MEETUP)));
    }
}
