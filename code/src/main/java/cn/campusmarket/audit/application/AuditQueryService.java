package cn.campusmarket.audit.application;

import cn.campusmarket.audit.domain.OperationLog;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AuditQueryService {
    private final AuditStore store;
    private final UserAccountStore accounts;
    private final AccessPolicy access;

    public AuditQueryService(AuditStore store, UserAccountStore accounts, AccessPolicy access) {
        this.store = store;
        this.accounts = accounts;
        this.access = access;
    }

    public List<OperationLog> search(long viewer, AuditQuery query) {
        var account = accounts.findById(viewer);
        if (account.isEmpty()) {
            throw new SecurityException("A verified account is required to read operation logs");
        }
        return store.search(query, access.canAdminister(account) ? null : viewer);
    }
}
