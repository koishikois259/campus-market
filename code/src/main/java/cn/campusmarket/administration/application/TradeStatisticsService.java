package cn.campusmarket.administration.application;

import cn.campusmarket.administration.domain.TradeStatistics;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import cn.campusmarket.user.domain.UserRole;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class TradeStatisticsService {
    private final TradeStatisticsStore statistics;
    private final UserAccountStore accounts;
    private final AccessPolicy access;

    public TradeStatisticsService(
            TradeStatisticsStore statistics, UserAccountStore accounts, AccessPolicy access) {
        this.statistics = statistics;
        this.accounts = accounts;
        this.access = access;
    }

    public TradeStatistics forSeller(long actor, Instant fromInclusive, Instant untilExclusive) {
        if (accounts.findById(actor)
                .filter(account -> account.hasRole(UserRole.SELLER))
                .isEmpty()) {
            throw new SecurityException("Only sellers can read their trade statistics");
        }
        return query(actor, fromInclusive, untilExclusive);
    }

    /** Pass no seller to aggregate across the platform. */
    public TradeStatistics forPlatform(
            long administrator, Long seller, Instant fromInclusive, Instant untilExclusive) {
        if (!access.canAdminister(accounts.findById(administrator))) {
            throw new SecurityException("Only administrators can read platform statistics");
        }
        return query(seller, fromInclusive, untilExclusive);
    }

    private TradeStatistics query(Long seller, Instant from, Instant until) {
        if (from != null && until != null && !from.isBefore(until)) {
            throw new IllegalArgumentException("The completion period must have a positive length");
        }
        return statistics.completedTrades(seller, from, until);
    }
}
