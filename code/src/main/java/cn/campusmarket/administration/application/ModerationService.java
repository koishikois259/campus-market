package cn.campusmarket.administration.application;

import cn.campusmarket.administration.domain.AccountRestriction;
import cn.campusmarket.administration.domain.Report;
import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.order.application.OrderStore;
import cn.campusmarket.product.application.ProductCatalog;
import cn.campusmarket.product.application.ProductStore;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModerationService {
    private final ModerationStore store;
    private final ProductCatalog catalog;
    private final ProductStore products;
    private final OrderStore orders;
    private final UserAccountStore accounts;
    private final AccessPolicy access;
    private final Clock clock;

    public ModerationService(
            ModerationStore store,
            ProductCatalog catalog,
            ProductStore products,
            OrderStore orders,
            UserAccountStore accounts,
            AccessPolicy access,
            Clock clock) {
        this.store = store;
        this.catalog = catalog;
        this.products = products;
        this.orders = orders;
        this.accounts = accounts;
        this.access = access;
        this.clock = clock;
    }

    @Transactional
    @Audited(value = Action.REPORT_SUBMITTED, subject = Subject.REPORT)
    public Report submit(long reporter, Report.Submission submission) {
        var viewer = accounts.findById(reporter);
        if (viewer.isEmpty()) {
            throw new SecurityException("A verified account is required to report");
        }
        var target = submission.target();
        if (target.type() == Report.TargetType.PRODUCT) {
            catalog.find(OptionalLong.of(reporter), target.id())
                    .orElseThrow(() -> new NoSuchElementException("Product does not exist"));
        } else {
            var order =
                    orders.find(target.id())
                            .orElseThrow(() -> new NoSuchElementException("Order does not exist"));
            if (!access.canReadOrder(
                    viewer, order.identity().buyerId(), order.identity().sellerId())) {
                throw new SecurityException("Only order participants may report an order");
            }
        }
        var report = new Report(UUID.randomUUID(), reporter, submission, clock.instant(), null);
        store.insert(report);
        return report;
    }

    @Transactional
    @Audited(value = Action.REPORT_REVIEWED, subject = Subject.REPORT, reason = 3)
    public Report review(long admin, UUID id, Report.Decision decision, String reason) {
        requireAdmin(admin);
        var report =
                store.lockReport(id)
                        .orElseThrow(() -> new NoSuchElementException("Report does not exist"));
        var resolved = report.reviewed(new Report.Review(admin, clock.instant(), decision, reason));
        if (decision == Report.Decision.RESTRICT_PRODUCT) {
            UUID productId = productFor(report.submission().target());
            products.findForUpdate(productId)
                    .orElseThrow(() -> new NoSuchElementException("Product does not exist"));
            store.restrictReservations(productId);
        }
        store.review(id, resolved.review());
        return resolved;
    }

    @Transactional(readOnly = true)
    public List<Report> pendingReports(long admin, int limit, int offset) {
        requireAdmin(admin);
        requirePage(limit, offset);
        return store.reports(null, true, limit, offset);
    }

    @Transactional(readOnly = true)
    public List<Report> reviewedAndPendingReports(long admin, int limit, int offset) {
        requireAdmin(admin);
        requirePage(limit, offset);
        return store.reports(null, false, limit, offset);
    }

    @Transactional(readOnly = true)
    public List<Report> myReports(long reporter, int limit, int offset) {
        if (accounts.findById(reporter).isEmpty()) {
            throw new SecurityException("A verified account is required");
        }
        requirePage(limit, offset);
        return store.reports(reporter, false, limit, offset);
    }

    @Transactional
    @Audited(value = Action.ACCOUNT_RESTRICTED, subject = Subject.ACCOUNT, reason = 3)
    public AccountRestriction restrict(long admin, long accountId, Instant until, String reason) {
        requireAdmin(admin);
        lockAccount(accountId);
        var now = clock.instant();
        var restriction =
                new AccountRestriction(
                        UUID.randomUUID(), accountId, admin, now, until, reason, null);
        store.activeRestriction(accountId, now)
                .ifPresent(
                        previous ->
                                store.release(
                                        previous.id(),
                                        new AccountRestriction.Release(
                                                admin, now, restriction.reason())));
        store.impose(restriction);
        return restriction;
    }

    @Transactional
    @Audited(value = Action.ACCOUNT_RESTRICTION_RELEASED, subject = Subject.ACCOUNT, reason = 2)
    public void release(long admin, long accountId, String reason) {
        requireAdmin(admin);
        lockAccount(accountId);
        var release = new AccountRestriction.Release(admin, clock.instant(), reason);
        var active =
                store.activeRestriction(accountId, release.at())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "The account has no active restriction"));
        store.release(active.id(), release);
    }

    @Transactional(readOnly = true)
    public List<AccountRestriction> accountHistory(
            long admin, long accountId, int limit, int offset) {
        requireAdmin(admin);
        requirePage(limit, offset);
        return store.restrictions(accountId, limit, offset);
    }

    private UUID productFor(Report.Target target) {
        if (target.type() == Report.TargetType.PRODUCT) {
            return target.id();
        }
        return orders.find(target.id())
                .orElseThrow(() -> new NoSuchElementException("Order does not exist"))
                .identity()
                .productId();
    }

    private void lockAccount(long accountId) {
        if (!store.lockAccount(accountId)) {
            throw new NoSuchElementException("Account does not exist");
        }
    }

    private void requireAdmin(long actor) {
        if (!access.canAdminister(accounts.findById(actor))) {
            throw new SecurityException("Administrator permission is required");
        }
    }

    private static void requirePage(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid page");
        }
    }
}
