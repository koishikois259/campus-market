package cn.campusmarket.administration.infrastructure;

import cn.campusmarket.administration.application.ModerationStore;
import cn.campusmarket.administration.domain.AccountRestriction;
import cn.campusmarket.administration.domain.Report;
import cn.campusmarket.product.domain.ProductImage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcModerationStore implements ModerationStore {
    private static final TypeReference<List<ProductImage>> EVIDENCE = new TypeReference<>() {};
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcModerationStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void insert(Report report) {
        var submission = report.submission();
        var target = submission.target();
        String id = target.id().toString();
        jdbc.update(
                """
                INSERT INTO market_report
                    (id, reporter_id, product_id, order_id, category, description, evidence,
                     submitted_at_utc)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                report.id().toString(),
                report.reporterId(),
                target.type() == Report.TargetType.PRODUCT ? id : null,
                target.type() == Report.TargetType.ORDER ? id : null,
                submission.category().name(),
                submission.description(),
                encode(submission.evidence()),
                utc(report.submittedAt()));
    }

    @Override
    public Optional<Report> lockReport(UUID id) {
        return jdbc.query(
                "SELECT * FROM market_report WHERE id = ? FOR UPDATE",
                rows -> rows.next() ? Optional.of(readReport(rows)) : Optional.empty(),
                id.toString());
    }

    @Override
    public void review(UUID id, Report.Review review) {
        jdbc.update(
                """
                UPDATE market_report SET reviewed_by = ?, reviewed_at_utc = ?, decision = ?,
                    decision_reason = ? WHERE id = ?
                """,
                review.reviewerId(),
                utc(review.at()),
                review.decision().name(),
                review.reason(),
                id.toString());
    }

    @Override
    public List<Report> reports(Long reporterId, boolean pendingOnly, int limit, int offset) {
        return List.copyOf(
                jdbc.query(
                        """
                SELECT * FROM market_report
                WHERE (? IS NULL OR reporter_id = ?) AND (? = FALSE OR reviewed_by IS NULL)
                ORDER BY submitted_at_utc DESC, id DESC LIMIT ? OFFSET ?
                """,
                        (row, index) -> readReport(row),
                        reporterId,
                        reporterId,
                        pendingOnly,
                        limit,
                        offset));
    }

    @Override
    public boolean lockAccount(long id) {
        return jdbc.query(
                "SELECT id FROM market_user WHERE id = ? FOR UPDATE",
                rows -> {
                    return rows.next();
                },
                id);
    }

    @Override
    public Optional<AccountRestriction> activeRestriction(long accountId, Instant at) {
        return jdbc.query(
                """
                SELECT * FROM account_restriction
                WHERE user_id = ? AND ended_at_utc IS NULL AND ends_at_utc > ?
                ORDER BY imposed_at_utc DESC, id DESC LIMIT 1 FOR UPDATE
                """,
                rows -> rows.next() ? Optional.of(readRestriction(rows)) : Optional.empty(),
                accountId,
                utc(at));
    }

    @Override
    public List<AccountRestriction> restrictions(long accountId, int limit, int offset) {
        return List.copyOf(
                jdbc.query(
                        """
                SELECT * FROM account_restriction WHERE user_id = ?
                ORDER BY imposed_at_utc DESC, id DESC LIMIT ? OFFSET ?
                """,
                        (row, index) -> readRestriction(row),
                        accountId,
                        limit,
                        offset));
    }

    @Override
    public void impose(AccountRestriction restriction) {
        jdbc.update(
                """
                INSERT INTO account_restriction
                    (id, user_id, imposed_by, imposed_at_utc, ends_at_utc, reason)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                restriction.id().toString(),
                restriction.accountId(),
                restriction.administratorId(),
                utc(restriction.start()),
                utc(restriction.end()),
                restriction.reason());
    }

    @Override
    public void release(UUID id, AccountRestriction.Release release) {
        jdbc.update(
                """
                UPDATE account_restriction SET ended_by = ?, ended_at_utc = ?, end_reason = ?
                WHERE id = ?
                """,
                release.administratorId(),
                utc(release.at()),
                release.reason(),
                id.toString());
    }

    @Override
    public boolean reservationsRestricted(UUID productId) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                SELECT reservations_restricted FROM market_product WHERE id = ? FOR UPDATE
                """,
                        Boolean.class,
                        productId.toString()));
    }

    @Override
    public void restrictReservations(UUID productId) {
        jdbc.update(
                "UPDATE market_product SET reservations_restricted = TRUE WHERE id = ?",
                productId.toString());
    }

    private Report readReport(ResultSet row) throws SQLException {
        String productId = row.getString("product_id");
        var target =
                productId == null
                        ? new Report.Target(Report.TargetType.ORDER, id(row, "order_id"))
                        : new Report.Target(Report.TargetType.PRODUCT, UUID.fromString(productId));
        var submission =
                new Report.Submission(
                        target,
                        Report.Category.valueOf(row.getString("category")),
                        row.getString("description"),
                        decode(row.getString("evidence")));
        return new Report(
                id(row, "id"),
                row.getLong("reporter_id"),
                submission,
                instant(row, "submitted_at_utc"),
                readReview(row));
    }

    private static Report.Review readReview(ResultSet row) throws SQLException {
        String decision = row.getString("decision");
        return decision == null
                ? null
                : new Report.Review(
                        row.getLong("reviewed_by"),
                        instant(row, "reviewed_at_utc"),
                        Report.Decision.valueOf(decision),
                        row.getString("decision_reason"));
    }

    private static AccountRestriction readRestriction(ResultSet row) throws SQLException {
        var releasedAt = instant(row, "ended_at_utc");
        var release =
                releasedAt == null
                        ? null
                        : new AccountRestriction.Release(
                                row.getLong("ended_by"), releasedAt, row.getString("end_reason"));
        return new AccountRestriction(
                id(row, "id"),
                row.getLong("user_id"),
                row.getLong("imposed_by"),
                instant(row, "imposed_at_utc"),
                instant(row, "ends_at_utc"),
                row.getString("reason"),
                release);
    }

    private String encode(List<ProductImage> evidence) {
        try {
            return json.writeValueAsString(evidence);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not encode report evidence", failure);
        }
    }

    private List<ProductImage> decode(String evidence) {
        try {
            return json.readValue(evidence, EVIDENCE);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Invalid stored report evidence", failure);
        }
    }

    private static UUID id(ResultSet row, String column) throws SQLException {
        return UUID.fromString(row.getString(column));
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
