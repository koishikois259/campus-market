package cn.campusmarket.aftersale.infrastructure;

import cn.campusmarket.aftersale.application.AfterSaleService;
import cn.campusmarket.aftersale.application.AfterSaleStore;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AfterSaleReminderJob {
    private static final Logger LOG = LoggerFactory.getLogger(AfterSaleReminderJob.class);
    private final AfterSaleStore store;
    private final AfterSaleService service;
    private final Clock clock;

    public AfterSaleReminderJob(AfterSaleStore store, AfterSaleService service, Clock clock) {
        this.store = store;
        this.service = service;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void remindOverdueReplies() {
        for (var request : store.dueReplyReminders(clock.instant(), 100)) {
            var claim = request.claim();
            try {
                service.remindOverdueReply(claim.orderId(), claim.id());
            } catch (RuntimeException failure) {
                LOG.warn("Could not record the seller reply reminder for {}", claim.id(), failure);
            }
        }
    }
}
