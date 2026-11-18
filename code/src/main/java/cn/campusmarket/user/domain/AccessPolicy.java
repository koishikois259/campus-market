package cn.campusmarket.user.domain;

import java.util.Optional;

/** Decisions use a trusted account and owner/assignee IDs loaded from the resource. */
public final class AccessPolicy {
    public boolean canManageProduct(Optional<UserAccount> actor, long sellerId) {
        return actor.filter(user -> user.hasRole(UserRole.SELLER) && user.id() == sellerId)
                .isPresent();
    }

    public boolean canReserveProduct(Optional<UserAccount> actor, long sellerId) {
        return actor.filter(user -> user.hasRole(UserRole.BUYER) && user.id() != sellerId)
                .isPresent();
    }

    public boolean canReadOrder(Optional<UserAccount> actor, long buyerId, long sellerId) {
        return actor.filter(
                        user ->
                                (user.hasRole(UserRole.BUYER) && user.id() == buyerId)
                                        || (user.hasRole(UserRole.SELLER) && user.id() == sellerId))
                .isPresent();
    }

    public boolean canHandleDeliveryTask(Optional<UserAccount> actor, long assigneeId) {
        return actor.filter(
                        user -> user.hasRole(UserRole.DELIVERY_AGENT) && user.id() == assigneeId)
                .isPresent();
    }

    public boolean canAdminister(Optional<UserAccount> actor) {
        return actor.filter(user -> user.hasRole(UserRole.ADMIN)).isPresent();
    }
}
