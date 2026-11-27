package cn.campusmarket.user.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AccessPolicyTest {
    private final AccessPolicy policy = new AccessPolicy();
    private final Optional<UserAccount> guest = Optional.empty();
    private final Optional<UserAccount> seller = account(1);
    private final Optional<UserAccount> buyer = account(2);
    private final Optional<UserAccount> outsider = account(3);
    private final Optional<UserAccount> courier = account(4, UserRole.DELIVERY_AGENT);
    private final Optional<UserAccount> admin = account(5, UserRole.ADMIN);

    @Test
    void ownersManageProductsAndOtherBuyersReserveThem() {
        assertTrue(policy.canManageProduct(seller, 1));
        assertFalse(policy.canManageProduct(guest, 1));
        assertFalse(policy.canManageProduct(buyer, 1));
        assertFalse(policy.canManageProduct(admin, 1));

        assertTrue(policy.canReserveProduct(buyer, 1));
        assertFalse(policy.canReserveProduct(seller, 1));
        assertFalse(policy.canReserveProduct(guest, 1));
    }

    @Test
    void onlyOrderParticipantsCanUseTheOrdinaryOrderView() {
        assertTrue(policy.canReadOrder(buyer, 2, 1));
        assertTrue(policy.canReadOrder(seller, 2, 1));
        assertFalse(policy.canReadOrder(guest, 2, 1));
        assertFalse(policy.canReadOrder(outsider, 2, 1));
        assertFalse(policy.canReadOrder(admin, 2, 1));
    }

    @Test
    void deliveryPermissionAndTaskAssignmentAreBothRequired() {
        assertTrue(policy.canHandleDeliveryTask(courier, 4));
        assertFalse(policy.canHandleDeliveryTask(courier, 9));
        assertFalse(policy.canHandleDeliveryTask(buyer, 2));
        assertFalse(policy.canHandleDeliveryTask(admin, 5));
        assertFalse(policy.canHandleDeliveryTask(guest, 4));
    }

    @Test
    void administrativeActionsRequireExplicitAdminRole() {
        assertTrue(policy.canAdminister(admin));
        assertFalse(policy.canAdminister(guest));
        assertFalse(policy.canAdminister(buyer));
        assertFalse(policy.canAdminister(courier));
    }

    private static Optional<UserAccount> account(long id, UserRole... roles) {
        return Optional.of(new UserAccount(id, "user" + id + "@example.edu", Set.of(roles)));
    }
}
