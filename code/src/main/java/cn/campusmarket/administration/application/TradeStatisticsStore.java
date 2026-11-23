package cn.campusmarket.administration.application;

import cn.campusmarket.administration.domain.TradeStatistics;
import java.time.Instant;

public interface TradeStatisticsStore {
    TradeStatistics completedTrades(Long sellerId, Instant fromInclusive, Instant untilExclusive);
}
