package cn.campusmarket.aftersale.application;

import cn.campusmarket.aftersale.domain.AfterSaleRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Writers hold the original order row lock for both the request and its activity. */
public interface AfterSaleStore {
    record Activity(Long actorId, Action action, String note, Instant at) {}

    enum Action {
        SUBMITTED,
        COMMENTED,
        SELLER_APPROVED,
        SELLER_REJECTED,
        ESCALATED,
        REVIEW_APPROVED,
        REVIEW_DENIED,
        RETURN_RECORDED,
        INSPECTION_PASSED,
        INSPECTION_EXCEPTION,
        INSPECTION_REOPENED,
        RETURN_DENIED,
        CLOSED_BY_BUYER,
        SELLER_RETURN_CONFIRMED,
        REFUND_FAILED,
        REFUNDED_ONLINE,
        REFUNDED_OFFLINE,
        RELIST_DRAFT_CREATED
    }

    Optional<AfterSaleRequest> find(UUID orderId, UUID requestId);

    Optional<AfterSaleRequest> findSubmission(UUID orderId, UUID submissionId);

    List<AfterSaleRequest> forOrder(UUID orderId);

    long reservedQuantity(UUID orderId);

    void insert(AfterSaleRequest request);

    void save(AfterSaleRequest request);

    void append(UUID requestId, Activity activity);

    List<Activity> history(UUID requestId);

    List<AfterSaleRequest> overdueSellerReplies(Instant now, int limit, int offset);

    List<AfterSaleRequest> dueReplyReminders(Instant now, int limit);

    boolean markReplyReminded(UUID requestId, Instant at);

    List<AfterSaleRequest> pendingOnlineRefunds(int limit);

    List<AfterSaleRequest> failedRefunds(int limit, int offset);

    Optional<UUID> relistDraft(UUID requestId);

    void linkRelistDraft(UUID requestId, UUID productId);
}
