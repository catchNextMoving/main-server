package wcwdfu.weasel.payment.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.UUID
import wcwdfu.weasel.payment.domain.BillingKey
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.BillingKeyRepository
import wcwdfu.weasel.payment.infra.PaymentProductRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.domain.PaymentCustomer
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository

import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.api.request.PrepareSubscriptionRequest
import wcwdfu.weasel.payment.api.request.StartSubscriptionRequest
import wcwdfu.weasel.payment.api.response.PaymentCustomerResponse
import wcwdfu.weasel.payment.api.response.PrepareSubscriptionResponse
import wcwdfu.weasel.payment.api.response.StartSubscriptionResponse
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*
import java.util.function.Consumer
import java.util.function.Function
import java.util.function.Predicate
import java.util.function.Supplier

@Service
class SubscriptionPaymentService(
    private val portOnePaymentProperties: PortOnePaymentProperties,
    private val portOnePaymentClient: PortOnePaymentClient,
    private val userAccountService: UserAccountService,
    private val paymentProductRepository: PaymentProductRepository?,
    private val paymentTransactionRepository: PaymentTransactionRepository,
    private val billingKeyRepository: BillingKeyRepository,
    private val subscriptionRepository: UserSubscriptionRepository,
    private val transactionTemplate: TransactionTemplate
) {
    @Transactional(readOnly = true)
    fun prepare(googleSub: String?, request: PrepareSubscriptionRequest): PrepareSubscriptionResponse {
        portOnePaymentProperties.validateReady()
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val customer = PaymentCustomer.from(user)
        val plan = PaymentProducts.subscriptionPlan(paymentProductRepository!!, request.planCode)
        return PrepareSubscriptionResponse(
            portOnePaymentProperties.storeId(),
            portOnePaymentProperties.billingPaymentChannelKey(),
            BILLING_KEY_METHOD_CARD,
            "billing-key-" + UUID.randomUUID(),
            plan!!.name + " subscription",
            plan.code,
            plan.name,
            plan.priceAmount,
            plan.currency,
            plan.billingPeriodDays!!,
            PaymentCustomerResponse.from(customer)
        )
    }

    fun start(googleSub: String?, request: StartSubscriptionRequest): StartSubscriptionResponse {
        require(!(request.billingKey == null || request.billingKey.isJavaBlank())) { "billingKey is required." }
        val prepared: PreparedSubscription? =
            transactionTemplate.execute<PreparedSubscription?>(TransactionCallback { status: TransactionStatus ->
                prepareFirstPayment(
                    googleSub,
                    request
                )
            })
        val payment = portOnePaymentClient.payWithBillingKey(
            prepared!!.paymentId!!,
            prepared.billingKey!!.billingKey,
            prepared.transaction!!.orderName,
            prepared.customer!!,
            prepared.transaction.amount,
            prepared.transaction.currency
        )
        val activated: ActivatedSubscription? =
            transactionTemplate.execute<ActivatedSubscription?>(TransactionCallback { status: TransactionStatus ->
                completeFirstPayment(
                    prepared.paymentId,
                    prepared.subscriptionId!!,
                    payment
                )
            })
        if (!activated!!.paid) return activated.toResponse(null, null)

        val nextPaymentId = "subscription-payment-" + UUID.randomUUID()
        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            prepareScheduledPayment(
                prepared.user,
                prepared.transaction.product!!,
                nextPaymentId
            )
        })
        val scheduledPayment = portOnePaymentClient.scheduleBillingKeyPayment(
            nextPaymentId,
            prepared.billingKey.billingKey,
            prepared.transaction.orderName,
            prepared.customer,
            prepared.transaction.amount,
            prepared.transaction.currency,
            activated.currentPeriodEnd!!
        )
        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            markNextPaymentScheduled(
                prepared.subscriptionId!!,
                scheduledPayment.paymentId,
                scheduledPayment.timeToPay
            )
        })
        return activated.toResponse(scheduledPayment.paymentId, scheduledPayment.timeToPay)
    }

    fun confirmScheduledPayment(paymentId: String?, payment: PortOnePayment): StartSubscriptionResponse {
        val activated: ActivatedSubscription? =
            transactionTemplate.execute<ActivatedSubscription?>(TransactionCallback { status: TransactionStatus ->
                completeScheduledPayment(
                    paymentId,
                    payment
                )
            })
        if (!activated!!.paid) return activated.toResponse(null, null)

        val schedule: PreparedSchedule? =
            transactionTemplate.execute<PreparedSchedule?>(TransactionCallback { status: TransactionStatus ->
                prepareNextSchedule(paymentId)
            })
        val scheduledPayment = portOnePaymentClient.scheduleBillingKeyPayment(
            schedule!!.nextPaymentId!!,
            schedule.billingKey!!.billingKey,
            schedule.orderName,
            schedule.customer!!,
            schedule.amount,
            schedule.currency,
            schedule.timeToPay!!
        )
        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            markNextPaymentScheduled(
                schedule.subscriptionId!!,
                scheduledPayment.paymentId,
                scheduledPayment.timeToPay
            )
        })
        return activated.toResponse(scheduledPayment.paymentId, scheduledPayment.timeToPay)
    }

    private fun prepareFirstPayment(googleSub: String?, request: StartSubscriptionRequest): PreparedSubscription {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val customer = PaymentCustomer.from(user)
        check(
            !subscriptionRepository.existsByUserAccountIdAndStatus(
                user.id,
                SubscriptionStatus.ACTIVE
            )
        ) { "Active subscription already exists." }
        val plan = PaymentProducts.subscriptionPlan(paymentProductRepository!!, request.planCode)
        val billingKey = billingKeyRepository.findByBillingKey(request.billingKey)
            .filter(Predicate { obj: BillingKey -> obj.active })
            .map<BillingKey>(Function { existing: BillingKey ->
                require(existing.belongsTo(user)) { "Billing key does not belong to current user." }
                existing
            })
            .orElseGet(Supplier {
                billingKeyRepository.save<BillingKey>(
                    BillingKey(
                        user,
                        request.billingKey,
                        PROVIDER_PORTONE,
                        portOnePaymentProperties.billingPaymentChannelKey()
                    )
                )
            })

        val paymentId = "subscription-payment-" + UUID.randomUUID()
        val transaction: PaymentTransaction = paymentTransactionRepository.save<PaymentTransaction>(
            wcwdfu.weasel.payment.domain.PaymentTransaction(
                user,
                plan,
                paymentId,
                wcwdfu.weasel.payment.domain.PaymentTransactionType.SUBSCRIPTION,
                SubscriptionPaymentService.Companion.PROVIDER_PORTONE,
                portOnePaymentProperties.billingPaymentChannelKey(),
                plan!!.name + " subscription"
            )
        )
        val subscription: UserSubscription = subscriptionRepository.save<UserSubscription>(
            wcwdfu.weasel.payment.domain.UserSubscription(
                user,
                plan,
                billingKey
            )
        )
        return PreparedSubscription(
            user,
            customer,
            billingKey,
            transaction,
            subscription.id,
            transaction.paymentId
        )
    }

    private fun completeFirstPayment(
        paymentId: String?,
        subscriptionId: Long,
        payment: PortOnePayment
    ): ActivatedSubscription {
        val transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Prepared subscription payment not found.") })
        PaymentTransactionVerifier.verifyMatchesPortOnePayment(transaction, payment)
        val subscription = subscriptionRepository.findById(subscriptionId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Prepared subscription not found.") })

        if (!payment.isPaid) {
            transaction.markFailed("PortOne billing-key payment status is " + payment.status + ".")
            subscription.markPastDue()
            return ActivatedSubscription(
                false,
                false,
                paymentId,
                transaction.product!!.code,
                null,
                0L,
                0L,
                null,
                null
            )
        }

        val paidAt = if (payment.paidAt == null) Instant.now() else payment.paidAt
        val billingAnchorDay = SubscriptionBillingPeriods.anchorDay(paidAt)
        val periodEnd = SubscriptionBillingPeriods.nextMonthlyPeriodEnd(paidAt, billingAnchorDay)
        transaction.markPaid(paidAt)
        subscription.activate(paidAt, periodEnd!!, billingAnchorDay)
        return ActivatedSubscription(
            true,
            true,
            paymentId,
            transaction.product!!.code,
            subscription.billingAnchorDay,
            subscription.periodTokenAmount,
            subscription.periodTokenRemaining,
            subscription.currentPeriodStart,
            subscription.currentPeriodEnd
        )
    }

    private fun markNextPaymentScheduled(subscriptionId: Long, paymentId: String?, scheduledAt: Instant?) {
        val subscription = subscriptionRepository.findById(subscriptionId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Subscription not found.") })
        subscription.scheduleNextPayment(paymentId, scheduledAt)
    }

    private fun prepareScheduledPayment(user: UserAccount?, plan: PaymentProduct, paymentId: String?) {
        paymentTransactionRepository.save<PaymentTransaction>(
            PaymentTransaction(
                user!!,
                plan,
                paymentId,
                PaymentTransactionType.SUBSCRIPTION,
                PROVIDER_PORTONE,
                portOnePaymentProperties.billingPaymentChannelKey(),
                plan.name + " subscription"
            )
        )
    }

    private fun completeScheduledPayment(paymentId: String?, payment: PortOnePayment): ActivatedSubscription {
        val transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Prepared subscription payment not found.") })
        PaymentTransactionVerifier.verifyMatchesPortOnePayment(transaction, payment)
        val subscription = subscriptionRepository.findByNextPaymentId(paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Subscription scheduled payment not found.") })

        if (subscription.status == SubscriptionStatus.CANCELED) {
            transaction.markFailed("Subscription was canceled before scheduled payment completion.")
            return ActivatedSubscription(
                false,
                false,
                paymentId,
                transaction.product!!.code,
                null,
                0L,
                0L,
                null,
                null
            )
        }
        if (!payment.isPaid) {
            transaction.markFailed("PortOne scheduled billing-key payment status is " + payment.status + ".")
            subscription.markPastDue()
            return ActivatedSubscription(
                false,
                false,
                paymentId,
                transaction.product!!.code,
                null,
                0L,
                0L,
                null,
                null
            )
        }

        val paidAt = if (payment.paidAt == null) Instant.now() else payment.paidAt
        val billingAnchorDay = if (subscription.billingAnchorDay == null)
            SubscriptionBillingPeriods.anchorDay(paidAt)
        else
            subscription.billingAnchorDay
        val periodEnd = SubscriptionBillingPeriods.nextMonthlyPeriodEnd(paidAt, billingAnchorDay!!)
        transaction.markPaid(paidAt)
        subscription.activate(paidAt, periodEnd!!, billingAnchorDay)
        return ActivatedSubscription(
            true,
            true,
            paymentId,
            transaction.product!!.code,
            subscription.billingAnchorDay,
            subscription.periodTokenAmount,
            subscription.periodTokenRemaining,
            subscription.currentPeriodStart,
            subscription.currentPeriodEnd
        )
    }

    private fun prepareNextSchedule(paidPaymentId: String?): PreparedSchedule {
        val paidTransaction = paymentTransactionRepository.findByPaymentId(paidPaymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Subscription payment not found.") })
        val subscription = subscriptionRepository.findByNextPaymentId(paidPaymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Subscription scheduled payment not found.") })

        val nextPaymentId = "subscription-payment-" + UUID.randomUUID()
        prepareScheduledPayment(subscription.getUserAccount(), paidTransaction.product!!, nextPaymentId)
        return PreparedSchedule(
            subscription.id,
            PaymentCustomer.from(subscription.getUserAccount()),
            subscription.billingKey,
            nextPaymentId,
            paidTransaction.orderName,
            paidTransaction.amount,
            paidTransaction.currency,
            subscription.currentPeriodEnd
        )
    }

    @kotlin.jvm.JvmRecord
    private data class PreparedSubscription(
        val user: UserAccount?,
        val customer: PaymentCustomer?,
        val billingKey: BillingKey?,
        val transaction: PaymentTransaction?,
        val subscriptionId: Long?,
        val paymentId: String?
    )

    @kotlin.jvm.JvmRecord
    private data class ActivatedSubscription(
        val paid: Boolean,
        val subscriptionActivated: Boolean,
        val paymentId: String?,
        val planCode: String?,
        val billingAnchorDay: Int?,
        val periodTokenAmount: Long,
        val periodTokenRemaining: Long,
        val currentPeriodStart: Instant?,
        val currentPeriodEnd: Instant?
    ) {
        fun toResponse(nextPaymentId: String?, nextPaymentScheduledAt: Instant?): StartSubscriptionResponse {
            return StartSubscriptionResponse(
                paid,
                subscriptionActivated,
                paymentId,
                planCode,
                billingAnchorDay,
                periodTokenAmount,
                periodTokenRemaining,
                currentPeriodStart,
                currentPeriodEnd,
                nextPaymentId,
                nextPaymentScheduledAt
            )
        }
    }

    @kotlin.jvm.JvmRecord
    private data class PreparedSchedule(
        val subscriptionId: Long?,
        val customer: PaymentCustomer?,
        val billingKey: BillingKey?,
        val nextPaymentId: String?,
        val orderName: String?,
        val amount: Long,
        val currency: String?,
        val timeToPay: Instant?
    )

    companion object {
        private const val PROVIDER_PORTONE = "PORTONE"
        private const val BILLING_KEY_METHOD_CARD = "CARD"
    }
}
