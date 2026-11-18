package cn.campusmarket.payment.infrastructure;

import cn.campusmarket.payment.application.PaymentService;
import cn.campusmarket.payment.application.PaymentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class PaymentWorkJob {
    private static final Logger LOG = LoggerFactory.getLogger(PaymentWorkJob.class);
    private final PaymentStore payments;
    private final PaymentService service;

    public PaymentWorkJob(PaymentStore payments, PaymentService service) {
        this.payments = payments;
        this.service = service;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void processDueWork() {
        for (var order : payments.pendingWork(100)) {
            try {
                service.processPending(order);
            } catch (RuntimeException failure) {
                LOG.warn("Could not process simulated funds for order {}", order, failure);
            }
        }
    }
}
