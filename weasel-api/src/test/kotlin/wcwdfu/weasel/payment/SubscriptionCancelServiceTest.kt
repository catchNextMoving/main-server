package wcwdfu.weasel.payment

import java.util.Optional
import wcwdfu.weasel.payment.domain.BillingKey
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.domain.UserSubscription

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository
import wcwdfu.weasel.payment.service.SubscriptionCancelService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*
import java.util.function.Consumer

@ExtendWith(MockitoExtension::class)
class SubscriptionCancelServiceTest {
    @Mock
    private lateinit var portOnePaymentClient: PortOnePaymentClient

    @Mock
    private lateinit var userAccountService: UserAccountService

    @Mock
    private lateinit var subscriptionRepository: UserSubscriptionRepository

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun cancelStopsNextPaymentAndKeepsCurrentPeriodEnd() {
        val user = user(1L)
        val subscription = activeSubscription(user)
        val periodEnd = subscription.currentPeriodEnd
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(
            subscriptionRepository.findByUserAccountIdAndStatus(
                1L,
                SubscriptionStatus.ACTIVE
            )
        )
            .thenReturn(Optional.of<UserSubscription>(subscription))
        executeTransactions()

        val response = service().cancel("google-sub")

        Assertions.assertThat(response!!.canceled).isTrue()
        Assertions.assertThat(response.planCode).isEqualTo("plus")
        Assertions.assertThat(response.currentPeriodEnd).isEqualTo(periodEnd)
        Assertions.assertThat<SubscriptionStatus?>(subscription.status).isEqualTo(SubscriptionStatus.CANCELED)
        Assertions.assertThat(subscription.nextPaymentId).isNull()
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).cancelScheduledPayment("subscription-payment-next")
    }

    private fun service(): SubscriptionCancelService {
        return SubscriptionCancelService(
            portOnePaymentClient,
            userAccountService,
            subscriptionRepository,
            transactionTemplate
        )
    }

    private fun activeSubscription(user: UserAccount?): UserSubscription {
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
        val billingKey = BillingKey(user!!, "billing-key-1", "PORTONE", "billing-channel-key")
        val subscription = UserSubscription(user, plan, billingKey)
        val start = Instant.parse("2026-06-12T00:00:00Z")
        subscription.activate(start, Instant.parse("2026-07-12T00:00:00Z"), 12)
        subscription.scheduleNextPayment("subscription-payment-next", subscription.currentPeriodEnd)
        return subscription
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }

    private fun executeTransactions() {
        org.mockito.kotlin.whenever(transactionTemplate.execute<Any?>(org.mockito.kotlin.anyOrNull<TransactionCallback<Any?>>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val callback = invocation.getArgument<TransactionCallback<*>?>(0)
                callback.doInTransaction(SimpleTransactionStatus())
            })
        Mockito.lenient().doAnswer(Answer { invocation: InvocationOnMock ->
            val callback = invocation.getArgument<Consumer<TransactionStatus>?>(0)
            callback.accept(SimpleTransactionStatus())
            null
        }).`when`<TransactionTemplate?>(transactionTemplate)
            .executeWithoutResult(org.mockito.kotlin.anyOrNull<Consumer<TransactionStatus>>())
    }
}
