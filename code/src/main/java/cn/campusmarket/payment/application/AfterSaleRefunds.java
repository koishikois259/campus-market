package cn.campusmarket.payment.application;

import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.product.domain.TradeTerms;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Validates online refunds while the caller holds the original order row lock. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class AfterSaleRefunds {
    public enum Outcome {
        AWAITING_SELLER_FUNDS,
        FAILED,
        SUCCEEDED
    }

    private final PaymentStore payments;
    private final ReturnFundsChannel funds;

    public AfterSaleRefunds(PaymentStore payments, ReturnFundsChannel funds) {
        this.payments = payments;
        this.funds = funds;
    }

    public PaymentChannel.Result recordSellerReturn(
            MarketOrder order, UUID requestId, BigDecimal amount) {
        var payment = requireOnlineCapture(order, amount);
        if (payment.settlement() != PaymentRecord.Work.SUCCEEDED) {
            throw new IllegalStateException("Seller funds are only needed after settlement");
        }
        return funds.execute(
                order.identity().id(),
                requestId,
                ReturnFundsChannel.Operation.SELLER_RETURN,
                amount);
    }

    public boolean sellerReturnRecorded(UUID orderId, UUID requestId) {
        return funds.recorded(orderId, requestId, ReturnFundsChannel.Operation.SELLER_RETURN);
    }

    public Outcome refund(MarketOrder order, UUID requestId, BigDecimal amount) {
        var payment = requireOnlineCapture(order, amount);
        UUID id = order.identity().id();
        if (funds.recorded(id, requestId, ReturnFundsChannel.Operation.REFUND)) {
            return Outcome.SUCCEEDED;
        }
        if (funds.totalRefunded(id).add(amount).compareTo(payment.amount()) > 0) {
            throw new IllegalStateException("Total refund exceeds the original online payment");
        }
        if (payment.settlement() == PaymentRecord.Work.SUCCEEDED
                && !sellerReturnRecorded(id, requestId)) {
            return Outcome.AWAITING_SELLER_FUNDS;
        }
        var result = funds.execute(id, requestId, ReturnFundsChannel.Operation.REFUND, amount);
        return result == PaymentChannel.Result.SUCCEEDED ? Outcome.SUCCEEDED : Outcome.FAILED;
    }

    private PaymentRecord requireOnlineCapture(MarketOrder order, BigDecimal amount) {
        if (order.status() != MarketOrder.Status.COMPLETED
                || order.paymentMethod() != TradeTerms.Payment.ONLINE
                || amount.signum() <= 0) {
            throw new IllegalStateException("An online completed sale is required");
        }
        var payment = payments.find(order.identity().id()).orElseThrow();
        if (payment.capture() != PaymentRecord.Capture.SUCCEEDED
                || payment.refund() != PaymentRecord.Work.NONE
                || amount.compareTo(payment.amount()) > 0) {
            throw new IllegalStateException("No eligible original payment for the refund");
        }
        return payment;
    }
}
