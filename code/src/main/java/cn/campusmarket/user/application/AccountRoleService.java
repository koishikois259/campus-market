package cn.campusmarket.user.application;

import cn.campusmarket.user.domain.AccessPolicy;
import java.util.NoSuchElementException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountRoleService {
    private final UserAccountStore accounts;
    private final AccessPolicy access;

    public AccountRoleService(UserAccountStore accounts, AccessPolicy access) {
        this.accounts = accounts;
        this.access = access;
    }

    /** The acting ID must come from the authenticated account, not the command payload. */
    @Transactional
    public void setDeliveryRole(long actingAccountId, long targetAccountId, boolean granted) {
        if (!access.canAdminister(accounts.findById(actingAccountId))) {
            throw new SecurityException("Only administrators can assign delivery permissions");
        }
        if (accounts.findById(targetAccountId).isEmpty()) {
            throw new NoSuchElementException("Target account does not exist");
        }
        accounts.setDeliveryRole(targetAccountId, granted);
    }
}
