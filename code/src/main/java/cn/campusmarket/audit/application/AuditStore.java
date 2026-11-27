package cn.campusmarket.audit.application;

import cn.campusmarket.audit.domain.OperationLog;
import java.util.List;

public interface AuditStore {
    void append(OperationLog entry);

    List<OperationLog> search(AuditQuery query, Long viewerScope);
}
