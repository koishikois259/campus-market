package cn.campusmarket.aftersale.application;

import cn.campusmarket.aftersale.domain.AfterSaleRequest;
import java.util.List;
import org.springframework.stereotype.Component;

/** Optional simulation entry point. Each refund is processed in its own order transaction. */
@Component
public class AfterSaleRefundWork {
    private final AfterSaleStore store;
    private final AfterSaleService service;

    public AfterSaleRefundWork(AfterSaleStore store, AfterSaleService service) {
        this.store = store;
        this.service = service;
    }

    public List<AfterSaleRequest> processPending(int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid batch size");
        }
        return store.pendingOnlineRefunds(limit).stream()
                .map(
                        request ->
                                service.processSimulatedRefund(
                                        request.claim().orderId(), request.claim().id()))
                .toList();
    }
}
