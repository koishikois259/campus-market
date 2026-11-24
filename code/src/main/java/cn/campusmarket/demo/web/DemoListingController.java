package cn.campusmarket.demo.web;

import cn.campusmarket.demo.application.DemoShop;
import cn.campusmarket.demo.application.DemoShop.Persona;
import cn.campusmarket.product.application.ProductCatalog;
import cn.campusmarket.product.application.ProductQuery;
import cn.campusmarket.product.application.ProductService;
import cn.campusmarket.product.application.ProductStore.Listing;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo")
@RequestMapping("/api/demo/listings")
public class DemoListingController {
    private final DemoShop shop;
    private final ProductService products;
    private final ProductCatalog catalog;

    public DemoListingController(DemoShop shop, ProductService products, ProductCatalog catalog) {
        this.shop = shop;
        this.products = products;
        this.catalog = catalog;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ListingChange submit(HttpSession session, @RequestBody ListingForm form) {
        long seller = actor(session, Persona.SELLER);
        return ListingChange.of(products.submitNewListing(seller, form.details()));
    }

    @GetMapping("/review-queue")
    public List<Listing> reviewQueue(HttpSession session) {
        long admin = actor(session, Persona.ADMIN);
        var query =
                new ProductQuery(
                        null, null, null, null, Product.Status.PENDING_REVIEW, null, 24, 0);
        return catalog.search(OptionalLong.of(admin), query);
    }

    @PostMapping(path = "/{id}/review", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ListingChange review(
            HttpSession session, @PathVariable UUID id, @RequestBody ReviewForm form) {
        long admin = actor(session, Persona.ADMIN);
        if (form.decision() == null) {
            throw new IllegalArgumentException("An administrator decision is required");
        }
        return ListingChange.of(products.review(admin, id, form.version(), form.decision()));
    }

    private long actor(HttpSession session, Persona required) {
        if (DemoCatalogController.persona(session) != required) {
            throw new SecurityException("This action requires the appropriate demo persona");
        }
        return shop.viewer(required).accountId();
    }

    public record ListingForm(
            String title,
            String description,
            String category,
            Integer quantity,
            TradeTerms.Type type,
            BigDecimal unitPrice,
            TradeTerms.AfterSale afterSale,
            TradeTerms.Confirmation confirmation,
            Set<TradeTerms.Payment> payments,
            Set<TradeTerms.Delivery> deliveries,
            TradeTerms.Acceptance acceptance) {
        private ProductDetails details() {
            var terms =
                    new TradeTerms(
                            type,
                            unitPrice,
                            afterSale,
                            confirmation,
                            payments,
                            deliveries,
                            acceptance);
            return new ProductDetails(
                    title,
                    description,
                    category,
                    ProductDetails.Condition.NEW_UNUSED,
                    null,
                    List.of(),
                    quantity,
                    terms);
        }
    }

    public record ReviewForm(long version, ReviewDecision decision) {}

    public record ListingChange(UUID id, Product.Status status) {
        static ListingChange of(Product product) {
            return new ListingChange(product.id(), product.status());
        }
    }
}
