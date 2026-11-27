package cn.campusmarket.demo.web;

import cn.campusmarket.demo.application.DemoShop;
import cn.campusmarket.demo.application.DemoShop.Persona;
import cn.campusmarket.demo.application.DemoShop.Viewer;
import cn.campusmarket.product.application.ProductCatalog;
import cn.campusmarket.product.application.ProductQuery;
import cn.campusmarket.product.application.ProductStore.Listing;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.TradeTerms;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo")
@RequestMapping("/api/demo")
public class DemoCatalogController {
    private static final String ACTIVE_PERSONA = Persona.class.getName();

    private final DemoShop shop;
    private final ProductCatalog catalog;

    public DemoCatalogController(DemoShop shop, ProductCatalog catalog) {
        this.shop = shop;
        this.catalog = catalog;
    }

    @GetMapping("/viewer")
    public Viewer viewer(HttpSession session) {
        return shop.viewer(persona(session));
    }

    @PostMapping(path = "/viewer", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Viewer switchViewer(HttpSession session, @RequestBody PersonaSelection selection) {
        if (selection.persona() == null) {
            throw new IllegalArgumentException("请选择演示身份。");
        }
        session.setAttribute(ACTIVE_PERSONA, selection.persona());
        return viewer(session);
    }

    @GetMapping("/products")
    public List<Listing> browse(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) TradeTerms.Type tradeType,
            @RequestParam(defaultValue = "0") int offset) {
        return catalog.search(
                OptionalLong.empty(),
                new ProductQuery(
                        keyword,
                        category,
                        minPrice,
                        maxPrice,
                        Product.Status.PUBLISHED,
                        tradeType,
                        24,
                        offset));
    }

    @GetMapping("/products/{id}")
    public ProductView detail(HttpSession session, @PathVariable UUID id) {
        var product =
                catalog.find(OptionalLong.of(viewer(session).accountId()), id)
                        .orElseThrow(() -> new NoSuchElementException("找不到该商品。"));
        return new ProductView(
                product.id(),
                product.sellerId(),
                shop.labelFor(product.sellerId()),
                product.version(),
                product.status(),
                product.details(),
                selectableOptions(product));
    }

    private static List<TradeTerms.Option> selectableOptions(Product product) {
        return product.details().terms().allowedOptions().stream()
                .sorted(
                        Comparator.comparing(
                                        (TradeTerms.Option option) ->
                                                option.payment().orElse(TradeTerms.Payment.ONLINE))
                                .thenComparing(TradeTerms.Option::delivery))
                .toList();
    }

    static Persona persona(HttpSession session) {
        return session.getAttribute(ACTIVE_PERSONA) instanceof Persona current
                ? current
                : Persona.BUYER;
    }

    public record PersonaSelection(Persona persona) {}

    public record ProductView(
            UUID id,
            long sellerId,
            String sellerLabel,
            long version,
            Product.Status status,
            ProductDetails details,
            List<TradeTerms.Option> options) {}
}
