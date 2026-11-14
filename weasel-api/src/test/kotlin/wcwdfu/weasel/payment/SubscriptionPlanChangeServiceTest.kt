package wcwdfu.weasel.payment

import java.util.HashMap
import java.util.Optional
import wcwdfu.weasel.payment.domain.BillingKey
import wcwdfu.weasel.payment.domain.PaymentCustomer
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.PaymentProductRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.PortOneScheduledPayment
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentMatchers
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
import wcwdfu.weasel.payment.api.request.ChangeSubscriptionPlanRequest
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.payment.service.SubscriptionPlanChangeService
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*
import java.util.function.Consumer

@ExtendWith(MockitoExtension::class)
class SubscriptionPlanChangeServiceTest {
    @Mock
    private lateinit var portOnePaymentClient: PortOnePaymentClient

    @Mock
    private lateinit var userAccountService: UserAccountService

    @Mock
    private lateinit var paymentProductRepository: PaymentProductRepository

    @Mock
    private lateinit var paymentTransactionRepository: PaymentTransactionRepository

    @Mock
    private lateinit var subscriptionRepository: UserSubscriptionRepository

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun changeRejectsMissingPlanBeforeBillingOrScheduling() {
        val user = user(1L)
        val current = activeSubscription(user, plan("plus", 9900L, 1650L, 100, 100L), 20L)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(subscriptionRepository.findByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE))
            .thenReturn(Optional.of(current))
        executeTransactions()
        Assertions.assertThatThrownBy { service().changePlan("google-sub", ChangeSubscriptionPlanRequest(null)) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("planCode is required.")
        Mockito.verifyNoInteractions(paymentProductRepository, paymentTransactionRepository, portOnePaymentClient)
    }

    @Test
    fun upgradePaysPriceDifferenceGrantsTokenDifferenceAndReschedulesNextPayment() {
        val user = user(1L)
        val plus = plan("plus", 9900L, 1650L, 100, 100L)
        val plusX2 = plan("plus_x2", 21900L, 3300L, 200, 200L)
        val subscription = activeSubscription(user, plus, 20L)
        val transactions = transactionStore(user, plus)
        val service = service()

        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(
            subscriptionRepository.findByUserAccountIdAndStatus(
                1L,
                SubscriptionStatus.ACTIVE
            )
        )
            .thenReturn(Optional.of<UserSubscription>(subscription))
        org.mockito.kotlin.whenever(subscriptionRepository.findById(20L))
            .thenReturn(Optional.of<UserSubscription>(subscription))
        org.mockito.kotlin.whenever(paymentProductRepository.findByCode("plus_x2"))
            .thenReturn(Optional.of<PaymentProduct>(plusX2))
        stubTransactionStore(transactions)
        org.mockito.kotlin.whenever(
            portOnePaymentClient.payWithBillingKey(
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<PaymentCustomer>(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            PortOnePayment(
                invocation.getArgument<String?>(0),
                "PAID",
                invocation.getArgument<Long?>(4),
                invocation.getArgument<String?>(5),
                Instant.parse("2026-06-12T00:00:00Z"),
                null,
                null
            )
        })
        org.mockito.kotlin.whenever(
            portOnePaymentClient.scheduleBillingKeyPayment(
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<PaymentCustomer>(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            PortOneScheduledPayment(
                invocation.getArgument<String?>(0),
                invocation.getArgument<Instant?>(6)
            )
        })
        executeTransactions()

        val response = service.changePlan(
            "google-sub",
            ChangeSubscriptionPlanRequest("plus_x2")
        )

        Assertions.assertThat(response.changeType).isEqualTo("UPGRADE")
        Assertions.assertThat(response.changedImmediately).isTrue()
        Assertions.assertThat(response.scheduledForNextPeriod).isFalse()
        Assertions.assertThat(response.currentPlanCode).isEqualTo("plus_x2")
        Assertions.assertThat(response.scheduledPlanCode).isNull()
        Assertions.assertThat(response.chargedAmount).isEqualTo(12000L)
        Assertions.assertThat(response.additionalTokenAmount).isEqualTo(1650L)
        Assertions.assertThat(response.periodTokenAmount).isEqualTo(3300L)
        Assertions.assertThat(response.periodTokenRemaining).isEqualTo(3300L)
        Assertions.assertThat(response.nextPaymentId).startsWith("subscription-payment-")
        Assertions.assertThat<PaymentProduct?>(subscription.getPlan()).isSameAs(plusX2)
        Assertions.assertThat<PaymentTransactionStatus?>(transactions.get("subscription-payment-old")!!.status)
            .isEqualTo(
                PaymentTransactionStatus.CANCELED
            )
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).cancelScheduledPayment("subscription-payment-old")
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId!!,
            "billing-key-1",
            "plus x2 subscription",
            PaymentCustomer.from(user),
            21900L,
            "KRW",
            subscription.currentPeriodEnd!!
        )
    }

    @Test
    fun downgradeKeepsCurrentPlanAndTokensThenSchedulesLowerPlanForNextPayment() {
        val user = user(1L)
        val plus = plan("plus", 9900L, 1650L, 100, 100L)
        val plusX2 = plan("plus_x2", 21900L, 3300L, 200, 200L)
        val subscription = activeSubscription(user, plusX2, 20L)
        val transactions = transactionStore(user, plusX2)
        val service = service()

        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(
            subscriptionRepository.findByUserAccountIdAndStatus(
                1L,
                SubscriptionStatus.ACTIVE
            )
        )
            .thenReturn(Optional.of<UserSubscription>(subscription))
        org.mockito.kotlin.whenever(subscriptionRepository.findById(20L))
            .thenReturn(Optional.of<UserSubscription>(subscription))
        org.mockito.kotlin.whenever(paymentProductRepository.findByCode("plus"))
            .thenReturn(Optional.of<PaymentProduct>(plus))
        stubTransactionStore(transactions)
        org.mockito.kotlin.whenever(
            portOnePaymentClient.scheduleBillingKeyPayment(
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<PaymentCustomer>(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            PortOneScheduledPayment(
                invocation.getArgument<String?>(0),
                invocation.getArgument<Instant?>(6)
            )
        })
        executeTransactions()

        val response = service.changePlan(
            "google-sub",
            ChangeSubscriptionPlanRequest("plus")
        )

        Assertions.assertThat(response.changeType).isEqualTo("DOWNGRADE")
        Assertions.assertThat(response.changedImmediately).isFalse()
        Assertions.assertThat(response.scheduledForNextPeriod).isTrue()
        Assertions.assertThat(response.currentPlanCode).isEqualTo("plus_x2")
        Assertions.assertThat(response.scheduledPlanCode).isEqualTo("plus")
        Assertions.assertThat(response.chargedAmount).isZero()
        Assertions.assertThat(response.additionalTokenAmount).isZero()
        Assertions.assertThat(response.periodTokenAmount).isEqualTo(3300L)
        Assertions.assertThat(response.periodTokenRemaining).isEqualTo(3300L)
        Assertions.assertThat<PaymentProduct?>(subscription.getPlan()).isSameAs(plusX2)
        Assertions.assertThat<PaymentProduct?>(subscription.scheduledPlan).isSameAs(plus)
        Assertions.assertThat<PaymentTransactionStatus?>(transactions.get("subscription-payment-old")!!.status)
            .isEqualTo(
                PaymentTransactionStatus.CANCELED
            )
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient, Mockito.never()).payWithBillingKey(
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<PaymentCustomer>(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<String>()
        )
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).cancelScheduledPayment("subscription-payment-old")
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId!!,
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW",
            subscription.currentPeriodEnd!!
        )
    }

    private fun service(): SubscriptionPlanChangeService {
        return SubscriptionPlanChangeService(
            PortOnePaymentProperties("api-secret", "store-id", "one-time-channel-key", "billing-channel-key"),
            portOnePaymentClient,
            userAccountService,
            paymentProductRepository,
            paymentTransactionRepository,
            subscriptionRepository,
            transactionTemplate
        )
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
        user.updateContactPhone(InternationalPhoneNumber.parse("+821012345678"))
        return user
    }

    private fun plan(code: String, amount: Long, tokenAmount: Long, weeklyLimit: Int, id: Long?): PaymentProduct {
        val plan = PaymentProduct(
            code,
            code.replace('_', ' '),
            PaymentProductType.SUBSCRIPTION,
            amount,
            "KRW",
            null,
            tokenAmount,
            30,
            weeklyLimit,
            true
        )
        ReflectionTestUtils.setField(plan, "id", id)
        return plan
    }

    private fun activeSubscription(user: UserAccount?, plan: PaymentProduct?, id: Long?): UserSubscription {
        val billingKey = BillingKey(user!!, "billing-key-1", "PORTONE", "billing-channel-key")
        ReflectionTestUtils.setField(billingKey, "id", 10L)
        val subscription = UserSubscription(user, plan, billingKey)
        ReflectionTestUtils.setField(subscription, "id", id)
        val start = Instant.parse("2026-06-12T00:00:00Z")
        subscription.activate(start, Instant.parse("2026-07-12T00:00:00Z"), 12)
        subscription.scheduleNextPayment("subscription-payment-old", subscription.currentPeriodEnd)
        return subscription
    }

    private fun transactionStore(user: UserAccount?, plan: PaymentProduct): MutableMap<String, PaymentTransaction> {
        val transactions: MutableMap<String, PaymentTransaction> = HashMap<String, PaymentTransaction>()
        val oldTransaction = PaymentTransaction(
            user!!,
            plan,
            "subscription-payment-old",
            PaymentTransactionType.SUBSCRIPTION,
            "PORTONE",
            "billing-channel-key",
            plan.name + " subscription"
        )
        transactions.put(oldTransaction.paymentId!!, oldTransaction)
        return transactions
    }

    private fun stubTransactionStore(transactions: MutableMap<String, PaymentTransaction>) {
        org.mockito.kotlin.whenever(
            paymentTransactionRepository.save<PaymentTransaction>(
                org.mockito.kotlin.any<PaymentTransaction>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val transaction = invocation.getArgument<PaymentTransaction?>(0)
            transactions.put(transaction.paymentId!!, transaction)
            transaction
        })
        Mockito.lenient()
            .`when`<Optional<PaymentTransaction>?>(paymentTransactionRepository.findByPaymentId(org.mockito.kotlin.anyOrNull<String>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                Optional.ofNullable<PaymentTransaction>(
                    transactions.get(invocation.getArgument<Any?>(0))
                )
            })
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
