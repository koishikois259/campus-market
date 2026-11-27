package cn.campusmarket.audit.infrastructure;

import cn.campusmarket.administration.domain.Report;
import cn.campusmarket.aftersale.domain.AfterSaleRequest;
import cn.campusmarket.audit.application.AuditStore;
import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Result;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.reservation.application.ReservationService;
import java.time.Clock;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class AuditInterceptor implements MethodInterceptor {
    private static final Logger LOG = LoggerFactory.getLogger(AuditInterceptor.class);

    private final ObjectProvider<AuditStore> store;
    private final ObjectProvider<PlatformTransactionManager> transactions;
    private final ObjectProvider<Clock> clock;

    AuditInterceptor(
            ObjectProvider<AuditStore> store,
            ObjectProvider<PlatformTransactionManager> transactions,
            ObjectProvider<Clock> clock) {
        this.store = store;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        var call = AuditedCall.from(invocation);
        Object value = invocation.proceed();

        if (!Boolean.FALSE.equals(value)) {
            Object result = value instanceof Optional<?> optional ? optional.orElse(null) : value;
            var outcome = outcome(call, result);
            append(call, call.target(result), outcome, true);
        }
        return value;
    }

    Object recordFailure(MethodInvocation invocation) throws Throwable {
        try {
            return invocation.proceed();
        } catch (RuntimeException failure) {
            saveRejection(AuditedCall.from(invocation), failure);
            throw failure;
        }
    }

    private void saveRejection(AuditedCall call, RuntimeException failure) {
        boolean rejected =
                failure instanceof SecurityException
                        || failure instanceof IllegalArgumentException
                        || failure instanceof NoSuchElementException
                        || (failure instanceof IllegalStateException && failure.getCause() == null);
        var outcome =
                rejected
                        ? new Outcome(Result.REJECTED, failure.getMessage())
                        : new Outcome(Result.FAILED, "Operation failed; see the application log");
        try {
            var independent = new TransactionTemplate(transactions.getObject());
            independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            independent.executeWithoutResult(
                    status -> append(call, call.target(null), outcome, false));
        } catch (RuntimeException auditFailure) {
            failure.addSuppressed(auditFailure);
            LOG.error("Could not record failed operation {}", call.audit().value(), auditFailure);
        }
    }

    private void append(AuditedCall call, Target target, Outcome outcome, boolean businessResult) {
        store.getObject()
                .append(
                        new OperationLog(
                                call.actor(),
                                clock.getObject().instant(),
                                call.audit().value(),
                                target.subject(),
                                target.id(),
                                target.orderId(),
                                outcome.result(),
                                truncate(outcome.reason()),
                                businessResult));
    }

    private static String truncate(String reason) {
        if (reason == null) {
            return null;
        }
        String clean = reason.strip();
        return clean.codePointCount(0, clean.length()) <= 500
                ? clean
                : clean.substring(0, clean.offsetByCodePoints(0, 500));
    }

    private static Outcome outcome(AuditedCall call, Object value) {
        if (value instanceof Report report && report.review() != null) {
            return new Outcome(
                    Result.SUCCEEDED,
                    report.review().decision().name() + ": " + report.review().reason());
        }
        if (value instanceof PaymentRecord payment) {
            return paymentOutcome(call.audit().value(), payment);
        }
        if (value instanceof AfterSaleRequest request) {
            return afterSaleOutcome(call, request);
        }
        return switch (call.audit().value()) {
            case FUNDS_PROCESSED, FUNDS_RETRIED -> new Outcome(Result.NO_CHANGE, null);
            case PAYMENT_STARTED -> new Outcome(Result.REJECTED, "The payment deadline passed");
            case CANCELLATION_ANSWERED -> cancellationOutcome(call, value);
            case ORDER_ACCEPTED -> acceptanceOutcome(value);
            case ORDER_EXPIRED -> new Outcome(Result.SUCCEEDED, "The order deadline passed");
            case ORDER_REJECTED -> new Outcome(Result.REJECTED, "The seller declined the order");
            case AFTER_SALE_OVERDUE_REMINDER ->
                    new Outcome(Result.SUCCEEDED, "No seller reply after 48 hours");
            case PRODUCT_REVIEWED -> reviewOutcome((ReviewDecision) call.arguments()[3]);
            default -> new Outcome(Result.SUCCEEDED, call.reason());
        };
    }

    private static Outcome acceptanceOutcome(Object value) {
        return value instanceof MarketOrder order && order.status() == MarketOrder.Status.CANCELLED
                ? new Outcome(Result.REJECTED, order.progress().closedReason())
                : new Outcome(Result.SUCCEEDED, null);
    }

    private static Outcome cancellationOutcome(AuditedCall call, Object value) {
        if (value instanceof MarketOrder order
                && order.status() == MarketOrder.Status.CANCELLED
                && ("SELLER_TIMEOUT".equals(order.progress().closedReason())
                        || "PAYMENT_TIMEOUT".equals(order.progress().closedReason()))) {
            return new Outcome(Result.REJECTED, order.progress().closedReason());
        }
        return new Outcome(
                Boolean.TRUE.equals(call.arguments()[3]) ? Result.SUCCEEDED : Result.REJECTED,
                null);
    }

    private static Outcome reviewOutcome(ReviewDecision decision) {
        return new Outcome(
                decision.outcome() == ReviewDecision.Outcome.APPROVED
                        ? Result.SUCCEEDED
                        : Result.REJECTED,
                decision.reason());
    }

    private static Outcome paymentOutcome(Action action, PaymentRecord payment) {
        if (action == Action.PAYMENT_SIMULATED || action == Action.PAYMENT_STARTED) {
            return payment.capture() == PaymentRecord.Capture.FAILED
                    ? new Outcome(Result.FAILED, "Simulated payment was declined")
                    : new Outcome(Result.SUCCEEDED, payment.capture().name());
        }
        if (payment.refund() == PaymentRecord.Work.FAILED
                || payment.settlement() == PaymentRecord.Work.FAILED) {
            return new Outcome(Result.FAILED, payment.lastFailure());
        }
        if (payment.refund() == PaymentRecord.Work.SUCCEEDED) {
            return new Outcome(Result.SUCCEEDED, "Cancellation refund succeeded");
        }
        if (payment.settlement() == PaymentRecord.Work.SUCCEEDED) {
            return new Outcome(Result.SUCCEEDED, "Settlement succeeded");
        }
        return new Outcome(Result.NO_CHANGE, null);
    }

    private static Outcome afterSaleOutcome(AuditedCall call, AfterSaleRequest request) {
        var action = call.audit().value();
        if (action == Action.AFTER_SALE_REFUNDED_SIMULATED
                || action == Action.AFTER_SALE_REFUND_RETRIED) {
            if (request.refundFailure() != null) {
                return new Outcome(Result.FAILED, request.refundFailure());
            }
            if (request.status() != AfterSaleRequest.Status.REFUNDED) {
                return new Outcome(Result.NO_CHANGE, "Refund conditions are not yet met");
            }
        }
        boolean declined =
                switch (action) {
                    case AFTER_SALE_SELLER_REPLIED,
                                    AFTER_SALE_REVIEWED,
                                    AFTER_SALE_INSPECTED,
                                    AFTER_SALE_INSPECTION_REVIEWED ->
                            !Boolean.TRUE.equals(call.arguments()[3]);
                    default -> false;
                };
        return new Outcome(declined ? Result.REJECTED : Result.SUCCEEDED, call.reason());
    }

    private record Outcome(Result result, String reason) {}

    private record Target(Subject subject, String id, UUID orderId) {}

    private record AuditedCall(Audited audit, Object[] arguments) {
        static AuditedCall from(MethodInvocation invocation) {
            return new AuditedCall(
                    invocation.getMethod().getAnnotation(Audited.class), invocation.getArguments());
        }

        Long actor() {
            return audit.system() ? null : (Long) arguments[0];
        }

        String reason() {
            return audit.reason() < 0 ? null : (String) arguments[audit.reason()];
        }

        Target target(Object value) {
            var subject = audit.subject();
            int index = audit.system() ? 0 : 1;
            Object object = arguments[index];
            if (value instanceof Report report) {
                return new Target(subject, report.id().toString(), null);
            }
            if (value instanceof MarketOrder order && audit.value() == Action.ORDER_RESERVED) {
                UUID id = order.identity().id();
                return new Target(subject, id.toString(), id);
            }
            if (object instanceof Report.Submission submission) {
                var target = submission.target();
                return target.type() == Report.TargetType.ORDER
                        ? new Target(Subject.ORDER, target.id().toString(), target.id())
                        : new Target(Subject.PRODUCT, target.id().toString(), null);
            }
            if (value instanceof Product product) {
                return new Target(subject, product.id().toString(), null);
            }
            if (object instanceof ReservationService.Request request) {
                return new Target(Subject.PRODUCT, request.productId().toString(), null);
            }
            if (subject == Subject.AFTER_SALE) {
                UUID order = (UUID) object;
                Object request = arguments[index + 1];
                String id =
                        value instanceof AfterSaleRequest saved
                                ? saved.claim().id().toString()
                                : id(request);
                return new Target(subject, id, order);
            }
            return new Target(subject, id(object), subject == Subject.ORDER ? (UUID) object : null);
        }

        private static String id(Object subject) {
            return subject instanceof UUID || subject instanceof Long ? subject.toString() : null;
        }
    }
}
