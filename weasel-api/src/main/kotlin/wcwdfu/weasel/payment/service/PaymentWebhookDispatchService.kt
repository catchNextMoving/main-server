package wcwdfu.weasel.payment.service

import org.springframework.stereotype.Service
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import java.util.function.Supplier

@Service
class PaymentWebhookDispatchService(
    private val paymentTransactionRepository: PaymentTransactionRepository,
    private val oneTimePaymentService: OneTimePaymentService,
    private val oneTimePaymentRefundService: OneTimePaymentRefundService,
    private val subscriptionPaymentService: SubscriptionPaymentService
) {
    fun confirmPreparedPayment(paymentId: String?, payment: PortOnePayment) {
        val transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Prepared payment transaction not found.") })
        if (transaction.transactionType == PaymentTransactionType.ONE_TIME) {
            if (oneTimePaymentRefundService.completeRequestedRefund(paymentId, payment)) return
            oneTimePaymentService.confirmPreparedPayment(paymentId, payment)
            return
        }
        if (transaction.transactionType == PaymentTransactionType.SUBSCRIPTION) {
            if (transaction.isPaid) return
            subscriptionPaymentService.confirmScheduledPayment(paymentId, payment)
            return
        }
        throw IllegalStateException("Unsupported payment transaction type: " + transaction.transactionType)
    }
}
