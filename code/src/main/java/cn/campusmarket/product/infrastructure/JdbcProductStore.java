package cn.campusmarket.product.infrastructure;

import cn.campusmarket.product.application.ProductQuery;
import cn.campusmarket.product.application.ProductStore;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ProductImage;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Keeps SQL, row mapping and the JSON representation out of the product model. */
@Repository
public class JdbcProductStore implements ProductStore {
    private static final String SELECT_PRODUCT =
            """
            SELECT id, seller_id, version, status, title, description, category, item_condition,
                   wear_notes, images, available_quantity, active_trade_count,
                   relist_remaining_limit, trade_type, unit_price,
                   after_sale, confirmation_mode, acceptance_mode, payment_methods,
                   delivery_methods
            FROM market_product WHERE id = :id
            """;
    private static final String INSERT_PRODUCT =
            """
            INSERT INTO market_product
              (id, seller_id, version, status, title, description, category, item_condition,
               wear_notes, images, available_quantity, relist_remaining_limit, trade_type,
               unit_price, after_sale, confirmation_mode, acceptance_mode, payment_methods,
               delivery_methods)
            VALUES
              (:id, :seller, :version, :status, :title, :description, :category, :condition,
               :wear, :images, :quantity, :relistLimit, :type, :price, :afterSale, :confirmation,
               :acceptance, :payments, :deliveries)
            """;
    private static final String UPDATE_PRODUCT =
            """
            UPDATE market_product SET
              version = :version, status = :status, title = :title, description = :description,
              category = :category, item_condition = :condition,
              wear_notes = :wear, images = :images,
              available_quantity = :quantity, active_trade_count = :activeTrades,
              relist_remaining_limit = :relistLimit,
              trade_type = :type, unit_price = :price,
              after_sale = :afterSale, confirmation_mode = :confirmation,
              acceptance_mode = :acceptance,
              payment_methods = :payments, delivery_methods = :deliveries
            WHERE id = :id AND version = :previousVersion
            """;
    private static final String INSERT_REVIEW =
            """
            INSERT INTO market_product_review
              (product_id, reviewed_version, reviewer_id, outcome, reason, reviewed_at_utc)
            VALUES (:id, :version, :reviewer, :outcome, :reason, UTC_TIMESTAMP(6))
            """;
    private static final String SELECT_REVIEWS =
            """
            SELECT reviewed_version, reviewer_id, outcome, reason, reviewed_at_utc
            FROM market_product_review WHERE product_id = :id ORDER BY reviewed_version
            """;
    private static final String SELECT_LISTINGS =
            """
            SELECT id, seller_id, version, title, category, status, trade_type, unit_price,
                   available_quantity
            FROM market_product WHERE status = :status
            """;

    private static final TypeReference<List<ProductImage>> IMAGES = new TypeReference<>() {};
    private static final TypeReference<Set<TradeTerms.Payment>> PAYMENTS = new TypeReference<>() {};
    private static final TypeReference<Set<TradeTerms.Delivery>> DELIVERIES =
            new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcProductStore(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void insert(Product draft) {
        jdbc.update(INSERT_PRODUCT, productParameters(draft));
    }

    @Override
    public Optional<Product> find(UUID id) {
        return load(id, SELECT_PRODUCT);
    }

    @Override
    public Optional<Product> findForUpdate(UUID id) {
        return load(id, SELECT_PRODUCT + "FOR UPDATE");
    }

    private Optional<Product> load(UUID id, String sql) {
        return jdbc.query(
                sql,
                Map.of("id", id.toString()),
                rows -> rows.next() ? Optional.of(readProduct(rows)) : Optional.empty());
    }

    @Override
    public void update(Product product, long previousVersion) {
        var parameters = productParameters(product).addValue("previousVersion", previousVersion);
        if (jdbc.update(UPDATE_PRODUCT, parameters) != 1) {
            throw new IllegalStateException("Product changed before it could be saved");
        }
    }

    @Override
    public void appendReview(
            UUID productId, long reviewedVersion, long reviewerId, ReviewDecision decision) {
        var parameters =
                new MapSqlParameterSource()
                        .addValue("id", productId.toString())
                        .addValue("version", reviewedVersion)
                        .addValue("reviewer", reviewerId)
                        .addValue("outcome", decision.outcome().name())
                        .addValue("reason", decision.reason());
        jdbc.update(INSERT_REVIEW, parameters);
    }

    @Override
    public List<ReviewEntry> reviewHistory(UUID productId) {
        return jdbc.query(
                SELECT_REVIEWS,
                Map.of("id", productId.toString()),
                (rows, index) ->
                        new ReviewEntry(
                                rows.getLong("reviewed_version"),
                                rows.getLong("reviewer_id"),
                                new ReviewDecision(
                                        enumValue(rows, "outcome", ReviewDecision.Outcome.class),
                                        rows.getString("reason")),
                                rows.getObject("reviewed_at_utc", LocalDateTime.class)
                                        .toInstant(ZoneOffset.UTC)));
    }

    @Override
    public List<Listing> search(ProductQuery query, OptionalLong sellerScope) {
        var sql = new StringBuilder(SELECT_LISTINGS);
        var parameters = new MapSqlParameterSource("status", query.status().name());
        if (sellerScope.isPresent()) {
            sql.append(" AND seller_id = :seller");
            parameters.addValue("seller", sellerScope.getAsLong());
        }
        if (query.keyword() != null) {
            sql.append(
                    " AND (title LIKE :keyword ESCAPE '!' OR description LIKE :keyword ESCAPE"
                            + " '!')");
            parameters.addValue("keyword", containsPattern(query.keyword()));
        }
        if (query.category() != null) {
            sql.append(" AND category = :category");
            parameters.addValue("category", query.category());
        }
        if (query.minPrice() != null) {
            sql.append(" AND unit_price >= :minPrice");
            parameters.addValue("minPrice", query.minPrice());
        }
        if (query.maxPrice() != null) {
            sql.append(" AND unit_price <= :maxPrice");
            parameters.addValue("maxPrice", query.maxPrice());
        }
        if (query.tradeType() != null) {
            sql.append(" AND trade_type = :type");
            parameters.addValue("type", query.tradeType().name());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset");
        parameters.addValue("limit", query.limit()).addValue("offset", query.offset());
        return List.copyOf(
                jdbc.query(sql.toString(), parameters, (rows, index) -> readListing(rows)));
    }

    private Product readProduct(ResultSet rows) throws SQLException {
        var terms =
                new TradeTerms(
                        enumValue(rows, "trade_type", TradeTerms.Type.class),
                        rows.getBigDecimal("unit_price"),
                        enumValue(rows, "after_sale", TradeTerms.AfterSale.class),
                        enumValue(rows, "confirmation_mode", TradeTerms.Confirmation.class),
                        readJson(rows.getString("payment_methods"), PAYMENTS),
                        readJson(rows.getString("delivery_methods"), DELIVERIES),
                        enumValue(rows, "acceptance_mode", TradeTerms.Acceptance.class));
        var details =
                new ProductDetails(
                        rows.getString("title"),
                        rows.getString("description"),
                        rows.getString("category"),
                        enumValue(rows, "item_condition", ProductDetails.Condition.class),
                        rows.getString("wear_notes"),
                        readJson(rows.getString("images"), IMAGES),
                        rows.getObject("available_quantity", Integer.class),
                        terms);
        return Product.restore(
                UUID.fromString(rows.getString("id")),
                rows.getLong("seller_id"),
                rows.getLong("version"),
                enumValue(rows, "status", Product.Status.class),
                details,
                rows.getInt("active_trade_count"),
                rows.getObject("relist_remaining_limit", Integer.class));
    }

    private static Listing readListing(ResultSet rows) throws SQLException {
        return new Listing(
                UUID.fromString(rows.getString("id")),
                rows.getLong("seller_id"),
                rows.getLong("version"),
                rows.getString("title"),
                rows.getString("category"),
                enumValue(rows, "status", Product.Status.class),
                enumValue(rows, "trade_type", TradeTerms.Type.class),
                rows.getBigDecimal("unit_price"),
                rows.getObject("available_quantity", Integer.class));
    }

    private MapSqlParameterSource productParameters(Product product) {
        ProductDetails details = product.details();
        TradeTerms terms = details.terms();
        return new MapSqlParameterSource()
                .addValue("id", product.id().toString())
                .addValue("seller", product.sellerId())
                .addValue("version", product.version())
                .addValue("status", product.status().name())
                .addValue("title", details.title())
                .addValue("description", details.description())
                .addValue("category", details.category())
                .addValue("condition", enumName(details.condition()))
                .addValue("wear", details.wearNotes())
                .addValue("images", writeJson(details.images()))
                .addValue("quantity", details.availableQuantity())
                .addValue("activeTrades", product.activeTradeCount())
                .addValue("relistLimit", product.relistRemainingLimit())
                .addValue("type", enumName(terms.type()))
                .addValue("price", terms.unitPrice())
                .addValue("afterSale", enumName(terms.afterSale()))
                .addValue("confirmation", enumName(terms.confirmation()))
                .addValue("acceptance", terms.acceptance().name())
                .addValue("payments", writeJson(terms.payments()))
                .addValue("deliveries", writeJson(terms.deliveries()));
    }

    private static String containsPattern(String text) {
        return "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static <E extends Enum<E>> E enumValue(ResultSet rows, String column, Class<E> type)
            throws SQLException {
        String name = rows.getString(column);
        return name == null ? null : Enum.valueOf(type, name);
    }

    private <T> T readJson(String value, TypeReference<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Invalid JSON in stored product", failure);
        }
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not serialize product data", failure);
        }
    }
}
