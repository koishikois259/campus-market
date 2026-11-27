package cn.campusmarket.payment.application;

import cn.campusmarket.payment.domain.PaymentRecord;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** All updates are serialized by the related order lock. */
public interface PaymentStore {
    Optional<PaymentRecord> find(UUID orderId);

    void begin(UUID orderId, BigDecimal amount);

    void capture(UUID orderId, PaymentRecord.Capture outcome, Instant capturedAt);

    void requestRefund(UUID orderId, String reason);

    void finish(UUID orderId, PaymentChannel.Operation operation, PaymentChannel.Result result);

    List<UUID> pendingWork(int limit);

    List<UUID> failedWork(int limit, int offset);
}
