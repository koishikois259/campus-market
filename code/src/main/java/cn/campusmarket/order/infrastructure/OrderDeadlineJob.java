package cn.campusmarket.order.infrastructure;

import cn.campusmarket.order.application.OrderService;
import cn.campusmarket.order.application.OrderStore;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class OrderDeadlineJob {
    private static final Logger LOG = LoggerFactory.getLogger(OrderDeadlineJob.class);
    private final OrderStore orders;
    private final OrderService service;
    private final Clock clock;

    public OrderDeadlineJob(OrderStore orders, OrderService service, Clock clock) {
        this.orders = orders;
        this.service = service;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void expireDueOrders() {
        for (var id : orders.due(clock.instant(), 100)) {
            try {
                service.expire(id);
            } catch (RuntimeException failure) {
                LOG.warn("Could not expire order {}", id, failure);
            }
        }
    }
}
