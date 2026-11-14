package wcwdfu.weasel.payment

import java.util.Optional
import wcwdfu.weasel.payment.domain.BillingKey
import wcwdfu.weasel.payment.domain.PaymentCustomer
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.BillingKeyRepository
import wcwdfu.weasel.payment.infra.PaymentProductRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.PortOneScheduledPayment
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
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
import wcwdfu.weasel.payment.api.request.PrepareSubscriptionRequest
import wcwdfu.weasel.payment.api.request.StartSubscriptionRequest
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.payment.service.SubscriptionPaymentService
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*
import java.util.function.Consumer

@ExtendWith(MockitoExtension::class)
class SubscriptionPaymentServiceTest {
    @Mock
    private lateinit var portOnePaymentClient: PortOnePaymentClient

    @Mock
    private lateinit var userAccountService: UserAccountService

    @Mock
    private lateinit var paymentProductRepository: PaymentProductRepository

    @Mock
    private lateinit var paymentTransactionRepository: PaymentTransactionRepository

    @Mock
    private lateinit var billingKeyRepository: BillingKeyRepository

    @Mock
    private lateinit var subscriptionRepository: UserSubscriptionRepository

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun prepareRejectsMissingPlanBeforeRepositoryLookup() {
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user(1L))
        Assertions.assertThatThrownBy { service().prepare("google-sub", PrepareSubscriptionRequest(null)) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("planCode is required.")
        Mockito.verifyNoInteractions(paymentProductRepository, portOnePaymentClient)
    }

    @Test
    fun startRejectsMissingPlanBeforeBillingKeyOrPaymentWrites() {
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user(1L))
        executeTransactions()
        Assertions.assertThatThrownBy { service().start("google-sub", StartSubscriptionRequest(null, "billing-key")) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("planCode is required.")
        Mockito.verifyNoInteractions(paymentProductRepository, billingKeyRepository, paymentTransactionRepository, portOnePaymentClient)
    }

    @Test
    fun prepareReturnsBillingKeyIssueParameters() {
        val user = user(1L)
        val plan = plan("plus", 9900L)
        val service = service()
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(paymentProductRepository.findByCode("plus"))
            .thenReturn(Optional.of<PaymentProduct>(plan))

        val response = service.prepare(
            "google-sub",
            PrepareSubscriptionRequest("plus")
        )

        Assertions.assertThat(response.storeId).isEqualTo("store-id")
        Assertions.assertThat(response.channelKey).isEqualTo("billing-channel-key")
        Assertions.assertThat(response.billingKeyMethod).isEqualTo("CARD")
        Assertions.assertThat(response.issueId).startsWith("billing-key-")
        Assertions.assertThat(response.issueName).isEqualTo("plus subscription")
        Assertions.assertThat(response.planCode).isEqualTo("plus")
        Assertions.assertThat(response.amount).isEqualTo(9900L)
        Assertions.assertThat(response.billingPeriodDays).isEqualTo(30)
        Assertions.assertThat(response.customer!!.fullName).isEqualTo("User")
        Assertions.assertThat(response.customer.phoneNumber).isEqualTo("+821012345678")
        Assertions.assertThat(response.customer.email).isEqualTo("user@example.com")
    }

    @Test
    fun prepareRejectsUserWithoutPaymentContactPhone() {
        val user = user(1L)
        user.updateContactPhone(null)
        val service = service()
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.prepare(
                "google-sub",
                PrepareSubscriptionRequest("plus")
            )
        })
            .isInstanceOf(PaymentPhoneRequiredException::class.java)
            .hasMessageContaining("contact phone number")
        Mockito.verify<PaymentProductRepository>(paymentProductRepository, Mockito.never())
            .findByCode(org.mockito.kotlin.anyOrNull<String>())
    }

    @Test
    fun startStoresBillingKeyPaysImmediatelyAndActivatesSubscription() {
        val user = user(1L)
        val plan = plan("plus", 9900L)
        val billingKey = billingKey(user, "billing-key-1", 10L)
        val transaction = transaction(user, plan, "subscription-payment-1")
        val subscription = subscription(user, plan, billingKey, 20L)
        val paidAt = Instant.parse("2026-06-09T00:00:00Z")
        val service = service()

        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(subscriptionRepository.existsByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE))
            .thenReturn(false)
        org.mockito.kotlin.whenever(paymentProductRepository.findByCode("plus"))
            .thenReturn(Optional.of<PaymentProduct>(plan))
        org.mockito.kotlin.whenever(billingKeyRepository.findByBillingKey("billing-key-1")).thenReturn(
            Optional.empty<BillingKey>()
        )
        org.mockito.kotlin.whenever(
            billingKeyRepository.save<BillingKey>(
                org.mockito.kotlin.any<BillingKey>()
            )
        ).thenReturn(billingKey)
        org.mockito.kotlin.whenever(
            paymentTransactionRepository.save<PaymentTransaction>(
                org.mockito.kotlin.any<PaymentTransaction>()
            )
        ).thenReturn(transaction)
        org.mockito.kotlin.whenever(
            subscriptionRepository.save<UserSubscription>(
                org.mockito.kotlin.any<UserSubscription>()
            )
        ).thenReturn(subscription)
        org.mockito.kotlin.whenever(
            portOnePaymentClient.payWithBillingKey(
                "subscription-payment-1",
                "billing-key-1",
                "plus subscription",
                PaymentCustomer.from(user),
                9900L,
                "KRW"
            )
        ).thenReturn(PortOnePayment("subscription-payment-1", "PAID", 9900L, "KRW", paidAt, null, null))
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
        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("subscription-payment-1"))
            .thenReturn(
                Optional.of<PaymentTransaction>(transaction)
            )
        org.mockito.kotlin.whenever(subscriptionRepository.findById(20L))
            .thenReturn(Optional.of<UserSubscription>(subscription))
        executeTransactions()

        val response = service.start(
            "google-sub",
            StartSubscriptionRequest("plus", "billing-key-1")
        )

        Assertions.assertThat(response.paid).isTrue()
        Assertions.assertThat(response.subscriptionActivated).isTrue()
        Assertions.assertThat(response.planCode).isEqualTo("plus")
        Assertions.assertThat(response.billingAnchorDay).isEqualTo(9)
        Assertions.assertThat(response.periodTokenAmount).isEqualTo(1650L)
        Assertions.assertThat(response.periodTokenRemaining).isEqualTo(1650L)
        Assertions.assertThat(response.currentPeriodStart).isEqualTo(paidAt)
        Assertions.assertThat(response.currentPeriodEnd).isEqualTo(Instant.parse("2026-07-09T00:00:00Z"))
        Assertions.assertThat(response.nextPaymentId).startsWith("subscription-payment-")
        Assertions.assertThat(response.nextPaymentScheduledAt).isEqualTo(response.currentPeriodEnd)
        Assertions.assertThat<PaymentTransactionStatus?>(transaction.status)
            .isEqualTo(PaymentTransactionStatus.PAID)
        Assertions.assertThat<SubscriptionStatus?>(subscription.status).isEqualTo(SubscriptionStatus.ACTIVE)
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).payWithBillingKey(
            "subscription-payment-1",
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW"
        )
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId!!,
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW",
            response.currentPeriodEnd!!
        )
    }

    @Test
    fun scheduledPaymentKeepsOriginalBillingDayAfterShortFebruary() {
        val user = user(1L)
        val plan = plan("plus", 9900L)
        val billingKey = billingKey(user, "billing-key-1", 10L)
        val transaction = transaction(user, plan, "subscription-payment-feb")
        val subscription = subscription(user, plan, billingKey, 20L)
        subscription.activate(
            Instant.parse("2026-01-30T03:00:00Z"),
            Instant.parse("2026-02-28T03:00:00Z"),
            30
        )
        subscription.scheduleNextPayment("subscription-payment-feb", subscription.currentPeriodEnd)
        val paidAt = Instant.parse("2026-02-28T03:00:00Z")
        val service = service()

        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("subscription-payment-feb"))
            .thenReturn(
                Optional.of<PaymentTransaction>(transaction)
            )
        org.mockito.kotlin.whenever(subscriptionRepository.findByNextPaymentId("subscription-payment-feb"))
            .thenReturn(
                Optional.of<UserSubscription>(subscription)
            )
        org.mockito.kotlin.whenever(subscriptionRepository.findById(20L))
            .thenReturn(Optional.of<UserSubscription>(subscription))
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

        val response = service.confirmScheduledPayment(
            "subscription-payment-feb",
            PortOnePayment("subscription-payment-feb", "PAID", 9900L, "KRW", paidAt, null, null)
        )

        Assertions.assertThat(response.paid).isTrue()
        Assertions.assertThat(response.billingAnchorDay).isEqualTo(30)
        Assertions.assertThat(response.periodTokenAmount).isEqualTo(1650L)
        Assertions.assertThat(response.periodTokenRemaining).isEqualTo(1650L)
        Assertions.assertThat(response.currentPeriodStart).isEqualTo(paidAt)
        Assertions.assertThat(response.currentPeriodEnd).isEqualTo(Instant.parse("2026-03-30T03:00:00Z"))
        Assertions.assertThat(response.nextPaymentScheduledAt).isEqualTo(Instant.parse("2026-03-30T03:00:00Z"))
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient).scheduleBillingKeyPayment(
            response.nextPaymentId!!,
            "billing-key-1",
            "plus subscription",
            PaymentCustomer.from(user),
            9900L,
            "KRW",
            Instant.parse("2026-03-30T03:00:00Z")
        )
    }

    @Test
    fun startRejectsWhenActiveSubscriptionExists() {
        val user = user(1L)
        val service = service()
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(subscriptionRepository.existsByUserAccountIdAndStatus(1L, SubscriptionStatus.ACTIVE))
            .thenReturn(true)
        executeTransactions()

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.start(
                "google-sub",
                StartSubscriptionRequest("plus", "billing-key-1")
            )
        })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Active subscription")
    }

    private fun service(): SubscriptionPaymentService {
        return SubscriptionPaymentService(
            PortOnePaymentProperties("api-secret", "store-id", "one-time-channel-key", "billing-channel-key"),
            portOnePaymentClient,
            userAccountService,
            paymentProductRepository,
            paymentTransactionRepository,
            billingKeyRepository,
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

    private fun plan(code: String?, amount: Long): PaymentProduct {
        val plan = PaymentProduct(
            code,
            code,
            PaymentProductType.SUBSCRIPTION,
            amount,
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

    private fun billingKey(user: UserAccount?, billingKeyValue: String?, id: Long?): BillingKey {
        val billingKey = BillingKey(user!!, billingKeyValue, "PORTONE", "billing-channel-key")
        ReflectionTestUtils.setField(billingKey, "id", id)
        return billingKey
    }

    private fun transaction(user: UserAccount?, plan: PaymentProduct, paymentId: String?): PaymentTransaction {
        return PaymentTransaction(
            user!!,
            plan,
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            "PORTONE",
            "billing-channel-key",
            plan.name + " subscription"
        )
    }

    private fun subscription(
        user: UserAccount?,
        plan: PaymentProduct?,
        billingKey: BillingKey?,
        id: Long?
    ): UserSubscription {
        val subscription = UserSubscription(user, plan, billingKey)
        ReflectionTestUtils.setField(subscription, "id", id)
        return subscription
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
