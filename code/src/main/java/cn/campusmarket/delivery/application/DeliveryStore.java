package cn.campusmarket.delivery.application;

import cn.campusmarket.delivery.domain.DeliveryIssue;
import cn.campusmarket.delivery.domain.DeliveryTask;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Mutations are serialized using the parent order lock. */
public interface DeliveryStore {
    Optional<DeliveryTask> task(UUID orderId);

    List<DeliveryTask> assignedTo(long assignee, int limit, int offset);

    void insertTask(DeliveryTask task);

    void saveTask(DeliveryTask task);

    void report(
            UUID orderId, long actor, String reason, DeliveryIssue.GoodsState goods, Instant now);

    Optional<DeliveryIssue> latestIssue(UUID orderId);

    void saveIssue(DeliveryIssue issue);
}
