package cn.campusmarket.order.application;

import cn.campusmarket.order.domain.CancellationRequest;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Callers hold the order row lock while working with the cancellation request. */
public interface CancellationStore {
    Optional<CancellationRequest> latest(UUID orderId);

    void insert(UUID orderId, long requester, String reason, Instant now);

    void answer(long requestId, Long responder, CancellationRequest.Decision decision, Instant now);
}
