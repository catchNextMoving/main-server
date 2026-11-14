package wcwdfu.weasel.payment

import java.util.Optional

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.service.OneTimePaymentRefundService
import wcwdfu.weasel.payment.service.OneTimePaymentService
import wcwdfu.weasel.payment.service.PaymentWebhookDispatchService
import wcwdfu.weasel.payment.service.SubscriptionPaymentService
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.*

class PaymentWebhookDispatchServiceTest {
    private val paymentTransactionRepository: PaymentTransactionRepository =
        Mockito.mock<PaymentTransactionRepository>(
            PaymentTransactionRepository::class.java
        )
    private val oneTimePaymentService: OneTimePaymentService? =
        Mockito.mock<OneTimePaymentService>(OneTimePaymentService::class.java)
    private val oneTimePaymentRefundService: OneTimePaymentRefundService? =
        Mockito.mock<OneTimePaymentRefundService>(OneTimePaymentRefundService::class.java)
    private val subscriptionPaymentService: SubscriptionPaymentService? =
        Mockito.mock<SubscriptionPaymentService>(SubscriptionPaymentService::class.java)

    @Test
    fun subscriptionWebhookForAlreadyPaidTransactionIsIgnored() {
        val service = PaymentWebhookDispatchService(
            paymentTransactionRepository,
            oneTimePaymentService!!,
            oneTimePaymentRefundService!!,
            subscriptionPaymentService!!
        )
        val transaction = subscriptionTransaction("subscription-payment-1")
        transaction.markPaid(Instant.parse("2026-06-12T00:00:00Z"))
        val payment = PortOnePayment(
            "subscription-payment-1",
            "PAID",
            9900L,
            "KRW",
            Instant.parse("2026-06-12T00:00:00Z"),
            null,
            null
        )
        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("subscription-payment-1"))
            .thenReturn(Optional.of<PaymentTransaction>(transaction))

        service.confirmPreparedPayment("subscription-payment-1", payment)

        Mockito.verify<SubscriptionPaymentService>(subscriptionPaymentService, Mockito.never())
            .confirmScheduledPayment("subscription-payment-1", payment)
    }

    private fun subscriptionTransaction(paymentId: String?): PaymentTransaction {
        return PaymentTransaction(
            user(),
            plan(),
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            "PORTONE",
            "billing-channel-key",
            "plus subscription"
        )
    }

    private fun user(): UserAccount {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", 1L)
        return user
    }

    private fun plan(): PaymentProduct {
        val plan = PaymentProduct(
            "plus",
            "plus",
            PaymentProductType.SUBSCRIPTION,
            9900L,
            "KRW",
            null,
            1650L,
            30,
            100,
            true
        )
        ReflectionTestUtils.setField(plan, "id", 100L)
        return plan
    }
}
