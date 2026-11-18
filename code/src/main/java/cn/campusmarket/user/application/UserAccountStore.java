package cn.campusmarket.user.application;

import cn.campusmarket.user.domain.UserAccount;
import java.util.Optional;

public interface UserAccountStore {
    UserAccount findOrCreateVerifiedAccount(String normalizedEmail);

    Optional<UserAccount> findById(long id);

    void setDeliveryRole(long id, boolean granted);
}
