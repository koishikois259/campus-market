package cn.campusmarket.order.application;

import cn.campusmarket.order.domain.MarketOrder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderStore {
    void insert(MarketOrder order);

    void save(MarketOrder order);

    Optional<MarketOrder> find(UUID orderId);

    Optional<MarketOrder> lock(UUID orderId);

    Optional<MarketOrder> findRequest(long buyerId, UUID requestId);

    List<MarketOrder> history(long participantId, int limit, int offset);

    List<UUID> due(Instant now, int limit);
}
