package cn.campusmarket.demo.application;

import cn.campusmarket.product.application.ProductService;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ProductImage;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.user.application.UserAccountStore;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("demo")
public class DemoShop implements ApplicationRunner {
    public enum Persona {
        BUYER("zhou@campus.example", "周同学", "买方"),
        SELLER("lin@campus.example", "林同学", "卖方"),
        ADMIN("review@campus.example", "审核员", "管理员");

        private final String email;
        private final String label;
        private final String role;

        Persona(String email, String label, String role) {
            this.email = email;
            this.label = label;
            this.role = role;
        }
    }

    public record Viewer(Persona persona, String label, String role, long accountId) {}

    private final JdbcTemplate jdbc;
    private final UserAccountStore accounts;
    private final ProductService products;
    private final boolean requireMysqlSchema;

    public DemoShop(
            JdbcTemplate jdbc,
            UserAccountStore accounts,
            ProductService products,
            @Value("${campus.market.demo.require-mysql-schema:true}") boolean requireMysqlSchema) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.products = products;
        this.requireMysqlSchema = requireMysqlSchema;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (requireMysqlSchema
                && !"campus_market_demo"
                        .equals(jdbc.queryForObject("SELECT DATABASE()", String.class))) {
            throw new IllegalStateException(
                    "The demo profile requires the campus_market_demo schema");
        }
        ensureSeeded();
    }

    @Transactional
    public void resetDesktopDemoData() {
        if (requireMysqlSchema) {
            throw new IllegalStateException("Reset is only available in desktop demo mode");
        }
        jdbc.update("DELETE FROM simulated_return_fund_effect");
        jdbc.update("DELETE FROM after_sale_activity");
        jdbc.update("DELETE FROM after_sale_request");
        jdbc.update("DELETE FROM delivery_task");
        jdbc.update("DELETE FROM delivery_issue");
        jdbc.update("DELETE FROM simulated_fund_effect");
        jdbc.update("DELETE FROM order_payment");
        jdbc.update("DELETE FROM order_cancellation");
        jdbc.update("DELETE FROM market_report");
        jdbc.update("DELETE FROM market_order");
        jdbc.update("DELETE FROM market_product_review");
        jdbc.update("DELETE FROM market_product");
        jdbc.update("DELETE FROM operation_log");
        jdbc.update("DELETE FROM account_restriction");
        jdbc.update("DELETE FROM market_user_role");
        jdbc.update("DELETE FROM market_user");
        ensureSeeded();
    }

    private void ensureSeeded() {
        long seller = accounts.findOrCreateVerifiedAccount(Persona.SELLER.email).id();
        accounts.findOrCreateVerifiedAccount(Persona.BUYER.email);
        long admin = accounts.findOrCreateVerifiedAccount(Persona.ADMIN.email).id();
        jdbc.update(
                """
                INSERT INTO market_user_role (user_id, role_name) VALUES (?, 'ADMIN')
                ON DUPLICATE KEY UPDATE role_name = role_name
                """,
                admin);

        var hasProducts =
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM market_product WHERE seller_id = ?)",
                        Boolean.class,
                        seller);
        if (!Boolean.TRUE.equals(hasProducts)) {
            seedListings(seller, admin);
        }
    }

    public Viewer viewer(Persona persona) {
        Long id =
                jdbc.queryForObject(
                        "SELECT id FROM market_user WHERE email = ?", Long.class, persona.email);
        if (id == null) {
            throw new IllegalStateException("The demo account is unavailable");
        }
        return new Viewer(persona, persona.label, persona.role, id);
    }

    public String labelFor(long accountId) {
        String email =
                jdbc.query(
                        "SELECT email FROM market_user WHERE id = ?",
                        rows -> rows.next() ? rows.getString("email") : null,
                        accountId);
        if (email != null) {
            for (Persona persona : Persona.values()) {
                if (persona.email.equalsIgnoreCase(email)) {
                    return persona.label;
                }
            }
        }
        return "用户#" + accountId;
    }

    private void seedListings(long seller, long admin) {
        final var sale =
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        BigDecimal.TEN,
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE, TradeTerms.Payment.IN_PERSON),
                        Set.of(TradeTerms.Delivery.MEETUP));
        var gift =
                new TradeTerms(
                        TradeTerms.Type.GIFT,
                        BigDecimal.ZERO,
                        null,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(),
                        Set.of(TradeTerms.Delivery.MEETUP));
        var negotiated =
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        BigDecimal.valueOf(45),
                        TradeTerms.AfterSale.UNSUPPORTED,
                        TradeTerms.Confirmation.REQUIRED,
                        Set.of(),
                        Set.of());
        var lamp =
                new TradeTerms(
                        TradeTerms.Type.SALE,
                        BigDecimal.valueOf(25),
                        TradeTerms.AfterSale.SUPPORTED,
                        TradeTerms.Confirmation.SKIPPED,
                        Set.of(TradeTerms.Payment.ONLINE),
                        Set.of(TradeTerms.Delivery.MEETUP));
        publish(
                seller,
                admin,
                new ProductDetails(
                        "桌面绿植",
                        "宿舍搬迁，赠送一盆好养的桌面绿植。",
                        "生活用品",
                        ProductDetails.Condition.NEW_UNUSED,
                        null,
                        List.of(),
                        1,
                        gift));
        publish(
                seller,
                admin,
                new ProductDetails(
                        "暖光阅读台灯",
                        "暖光阅读灯，可调节照明角度。",
                        "生活用品",
                        ProductDetails.Condition.NEW_UNUSED,
                        null,
                        List.of(),
                        2,
                        lamp));
        publish(
                seller,
                admin,
                new ProductDetails(
                        "无线头戴式耳机",
                        "附收纳袋，接受预约后协商付款和交付。",
                        "数码电子",
                        ProductDetails.Condition.NEW_UNUSED,
                        null,
                        List.of(),
                        1,
                        negotiated));
        publish(
                seller,
                admin,
                new ProductDetails(
                        "高等数学教材（上册）",
                        "上学期课堂用书，内页少量铅笔笔记，无缺页，装订完好。",
                        "书籍教材",
                        ProductDetails.Condition.SECOND_HAND,
                        "封面右下角轻微磨损。",
                        List.of(new ProductImage("demo-book-cover", "image/png", 48_000)),
                        6,
                        sale));
    }

    private void publish(long seller, long admin, ProductDetails details) {
        var draft = products.createDraft(seller, details);
        var pending = products.submitForReview(seller, draft.id(), draft.version());
        products.review(admin, pending.id(), pending.version(), ReviewDecision.approval());
    }
}
