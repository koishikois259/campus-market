package cn.campusmarket.administration.application;

import cn.campusmarket.administration.domain.AccountRestriction;
import cn.campusmarket.administration.domain.Report;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ModerationStore {
    void insert(Report report);

    Optional<Report> lockReport(UUID id);

    void review(UUID id, Report.Review review);

    List<Report> reports(Long reporterId, boolean pendingOnly, int limit, int offset);

    boolean lockAccount(long id);

    Optional<AccountRestriction> activeRestriction(long accountId, Instant at);

    List<AccountRestriction> restrictions(long accountId, int limit, int offset);

    void impose(AccountRestriction restriction);

    void release(UUID id, AccountRestriction.Release release);

    boolean reservationsRestricted(UUID productId);

    void restrictReservations(UUID productId);
}
