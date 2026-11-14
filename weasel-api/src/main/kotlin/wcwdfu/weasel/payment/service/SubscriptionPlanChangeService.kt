package wcwdfu.weasel.payment.service

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.max
import java.util.UUID
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.PaymentProductRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.domain.PaymentCustomer
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository

import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.api.request.ChangeSubscriptionPlanRequest
import wcwdfu.weasel.payment.api.response.ChangeSubscriptionPlanResponse
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*
import java.util.function.Consumer
import java.util.function.Supplier

@Service
class SubscriptionPlanChangeService(
    private val portOnePaymentProperties: PortOnePaymentProperties,
    private val portOnePaymentClient: PortOnePaymentClient,
    private val userAccountService: UserAccountService,
    private val paymentProductRepository: PaymentProductRepository?,
    private val paymentTransactionRepository: PaymentTransactionRepository,
    private val subscriptionRepository: UserSubscriptionRepository,
    private val transactionTemplate: TransactionTemplate
) {
    fun changePlan(googleSub: String?, request: ChangeSubscriptionPlanRequest): ChangeSubscriptionPlanResponse {
        portOnePaymentProperties.validateReady()
        val prepared: PreparedPlanChange? =
            transactionTemplate.execute<PreparedPlanChange?>(TransactionCallback { status: TransactionStatus ->
                preparePlanChange(
                    googleSub,
                    request
                )
            })
        if (prepared!!.upgrade) {
            val payment = portOnePaymentClient.payWithBillingKey(
                prepared.paymentId!!,
                prepared.billingKey,
                prepared.orderName,
                prepared.customer!!,
                prepared.chargeAmount,
                prepared.currency
            )
            val applied: AppliedPlanChange? =
                transactionTemplate.execute<AppliedPlanChange?>(TransactionCallback { status: TransactionStatus ->
                    completeUpgrade(
                        prepared,
                        payment
                    )
                })
            if (!applied!!.changedImmediately) return applied.toResponse(null, null)
            return replaceNextSchedule(applied)
        }

        if (prepared.oldNextPaymentId != null && !prepared.oldNextPaymentId.isJavaBlank()) {
            portOnePaymentClient.cancelScheduledPayment(prepared.oldNextPaymentId)
        }
        val applied: AppliedPlanChange? =
            transactionTemplate.execute<AppliedPlanChange?>(TransactionCallback { status: TransactionStatus ->
                scheduleDowngrade(prepared)
            })
        return scheduleNextPayment(applied!!)
    }

    private fun preparePlanChange(googleSub: String?, request: ChangeSubscriptionPlanRequest): PreparedPlanChange {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val subscription = activeSubscription(user)
        val currentPlan = subscription.getPlan()
        val targetPlan = PaymentProducts.subscriptionPlan(paymentProductRepository!!, request.planCode)
        require(currentPlan.code != targetPlan!!.code) { "Target plan is already active." }
        check(currentPlan.currency == targetPlan.currency) { "Subscription plan currency cannot be changed." }
        val billingKey = subscription.billingKey
        check(!(billingKey == null || !billingKey.active)) { "Active billing key not found." }
        checkNotNull(subscription.currentPeriodEnd) { "Current subscription period end is missing." }

        val priceDiff = targetPlan.priceAmount - currentPlan.priceAmount
        val tokenDiff = targetPlan.subscriptionTokenAmount!! - currentPlan.subscriptionTokenAmount!!
        require(priceDiff != 0L) { "Target plan price is the same as the current plan." }
        check(!(priceDiff > 0L && tokenDiff < 0L)) { "Upgrade target token amount is lower than current plan." }

        var paymentId: String? = null
        var orderName = targetPlan.name + " subscription"
        if (priceDiff > 0L) {
            paymentId = "subscription-upgrade-" + UUID.randomUUID()
            orderName = targetPlan.name + " subscription upgrade"
            val transaction = PaymentTransaction(
                user,
                targetPlan,
                paymentId,
                PaymentTransactionType.SUBSCRIPTION,
                PROVIDER_PORTONE,
                portOnePaymentProperties.billingPaymentChannelKey(),
                orderName,
                priceDiff,
                targetPlan.currency
            )
            paymentTransactionRepository.save<PaymentTransaction>(transaction)
        }

        return PreparedPlanChange(
            user.id,
            PaymentCustomer.from(user),
            subscription.id,
            billingKey.billingKey,
            currentPlan.code,
            targetPlan.code,
            targetPlan.name,
            priceDiff > 0L,
            paymentId,
            orderName,
            max(priceDiff, 0L),
            targetPlan.currency,
            max(tokenDiff, 0L),
            subscription.currentPeriodEnd,
            subscription.nextPaymentId
        )
    }

    private fun completeUpgrade(prepared: PreparedPlanChange, payment: PortOnePayment): AppliedPlanChange {
        val transaction = paymentTransactionRepository.findByPaymentId(prepared.paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Prepared upgrade payment not found.") })
        PaymentTransactionVerifier.verifyMatchesPortOnePayment(transaction, payment)
        val subscription = subscriptionRepository.findById(prepared.subscriptionId!!)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Active subscription not found.") })

        if (!payment.isPaid) {
            transaction.markFailed("PortOne billing-key payment status is " + payment.status + ".")
            return AppliedPlanChange.notChanged(
                "UPGRADE",
                subscription,
                prepared.paymentId,
                prepared.chargeAmount,
                prepared.currency,
                prepared.additionalTokenAmount
            )
        }

        val targetPlan = PaymentProducts.subscriptionPlan(paymentProductRepository!!, prepared.targetPlanCode!!)
        transaction.markPaid(if (payment.paidAt == null) Instant.now() else payment.paidAt)
        subscription.applyImmediatePlanChange(targetPlan!!, prepared.additionalTokenAmount)
        return AppliedPlanChange.changed(
            "UPGRADE",
            true,
            false,
            subscription,
            prepared.paymentId,
            prepared.chargeAmount,
            prepared.currency,
            prepared.additionalTokenAmount
        )
    }

    private fun scheduleDowngrade(prepared: PreparedPlanChange): AppliedPlanChange {
        val subscription = subscriptionRepository.findById(prepared.subscriptionId!!)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Active subscription not found.") })
        val targetPlan = PaymentProducts.subscriptionPlan(paymentProductRepository!!, prepared.targetPlanCode!!)
        subscription.schedulePlanChange(targetPlan!!)
        markOldNextPaymentCanceled(prepared.oldNextPaymentId)
        return AppliedPlanChange.changed(
            "DOWNGRADE",
            false,
            true,
            subscription,
            null,
            0L,
            targetPlan.currency,
            0L
        )
    }

    private fun replaceNextSchedule(applied: AppliedPlanChange): ChangeSubscriptionPlanResponse {
        if (applied.oldNextPaymentId != null && !applied.oldNextPaymentId.isJavaBlank()) {
            portOnePaymentClient.cancelScheduledPayment(applied.oldNextPaymentId)
        }
        val preparedSchedule: AppliedPlanChange? =
            transactionTemplate.execute<AppliedPlanChange?>(TransactionCallback { status: TransactionStatus ->
                prepareReplacementSchedule(applied)
            })
        return scheduleNextPayment(preparedSchedule!!)
    }

    private fun prepareReplacementSchedule(applied: AppliedPlanChange): AppliedPlanChange {
        val subscription = subscriptionRepository.findById(applied.subscriptionId!!)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Active subscription not found.") })
        markOldNextPaymentCanceled(applied.oldNextPaymentId)
        return applied.withPreparedSchedule(prepareNextPaymentTransaction(subscription))
    }

    private fun scheduleNextPayment(applied: AppliedPlanChange): ChangeSubscriptionPlanResponse {
        val nextPayment: PreparedNextPayment? =
            transactionTemplate.execute<PreparedNextPayment?>(TransactionCallback { status: TransactionStatus ->
                prepareScheduleIfMissing(applied)
            })
        val scheduledPayment = portOnePaymentClient.scheduleBillingKeyPayment(
            nextPayment!!.paymentId!!,
            nextPayment.billingKey,
            nextPayment.orderName,
            nextPayment.customer!!,
            nextPayment.amount,
            nextPayment.currency,
            nextPayment.timeToPay!!
        )
        val marked: AppliedPlanChange? =
            transactionTemplate.execute<AppliedPlanChange?>(TransactionCallback { status: TransactionStatus ->
                markNextPaymentScheduled(
                    applied,
                    scheduledPayment.paymentId,
                    scheduledPayment.timeToPay
                )
            })
        return marked!!.toResponse(scheduledPayment.paymentId, scheduledPayment.timeToPay)
    }

    private fun prepareScheduleIfMissing(applied: AppliedPlanChange): PreparedNextPayment {
        if (applied.preparedNextPayment != null) return applied.preparedNextPayment
        val subscription = subscriptionRepository.findById(applied.subscriptionId!!)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Active subscription not found.") })
        return prepareNextPaymentTransaction(subscription)
    }

    private fun prepareNextPaymentTransaction(subscription: UserSubscription): PreparedNextPayment {
        val nextPlan = if (subscription.scheduledPlan == null)
            subscription.getPlan()
        else
            subscription.scheduledPlan
        val paymentId = "subscription-payment-" + UUID.randomUUID()
        val orderName = nextPlan!!.name + " subscription"
        val transaction = PaymentTransaction(
            subscription.getUserAccount(),
            nextPlan,
            paymentId,
            PaymentTransactionType.SUBSCRIPTION,
            PROVIDER_PORTONE,
            portOnePaymentProperties.billingPaymentChannelKey(),
            orderName
        )
        paymentTransactionRepository.save<PaymentTransaction>(transaction)
        return PreparedNextPayment(
            paymentId,
            subscription.billingKey!!.billingKey,
            orderName,
            PaymentCustomer.from(subscription.getUserAccount()),
            transaction.amount,
            transaction.currency,
            subscription.currentPeriodEnd
        )
    }

    private fun markNextPaymentScheduled(
        applied: AppliedPlanChange,
        paymentId: String?,
        scheduledAt: Instant?
    ): AppliedPlanChange {
        val subscription = subscriptionRepository.findById(applied.subscriptionId!!)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Active subscription not found.") })
        subscription.scheduleNextPayment(paymentId, scheduledAt)
        return applied.withSubscription(subscription)
    }

    private fun markOldNextPaymentCanceled(paymentId: String?) {
        if (paymentId == null || paymentId.isJavaBlank()) return
        paymentTransactionRepository.findByPaymentId(paymentId)
            .ifPresent(Consumer { transaction: PaymentTransaction -> transaction.markCanceled("Replaced by subscription plan change.") })
    }

    private fun activeSubscription(user: UserAccount): UserSubscription {
        return subscriptionRepository.findByUserAccountIdAndStatus(user.id, SubscriptionStatus.ACTIVE)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Active subscription not found.") })
    }

    @kotlin.jvm.JvmRecord
    private data class PreparedPlanChange(
        val userId: Long?,
        val customer: PaymentCustomer?,
        val subscriptionId: Long?,
        val billingKey: String?,
        val currentPlanCode: String?,
        val targetPlanCode: String?,
        val targetPlanName: String?,
        val upgrade: Boolean,
        val paymentId: String?,
        val orderName: String?,
        val chargeAmount: Long,
        val currency: String?,
        val additionalTokenAmount: Long,
        val currentPeriodEnd: Instant?,
        val oldNextPaymentId: String?
    )

    @kotlin.jvm.JvmRecord
    private data class AppliedPlanChange(
        val changeType: String?,
        val changedImmediately: Boolean,
        val scheduledForNextPeriod: Boolean,
        val subscriptionId: Long?,
        val currentPlanCode: String?,
        val scheduledPlanCode: String?,
        val paymentId: String?,
        val chargedAmount: Long,
        val currency: String?,
        val additionalTokenAmount: Long,
        val periodTokenAmount: Long,
        val periodTokenRemaining: Long,
        val currentPeriodEnd: Instant?,
        val oldNextPaymentId: String?,
        val preparedNextPayment: PreparedNextPayment?
    ) {
        fun withPreparedSchedule(preparedNextPayment: PreparedNextPayment): AppliedPlanChange {
            return AppliedPlanChange(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                subscriptionId,
                currentPlanCode,
                scheduledPlanCode,
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount,
                periodTokenAmount,
                periodTokenRemaining,
                currentPeriodEnd,
                oldNextPaymentId,
                preparedNextPayment
            )
        }

        fun withSubscription(subscription: UserSubscription): AppliedPlanChange {
            val scheduledPlan = subscription.scheduledPlan
            return AppliedPlanChange(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                subscription.id,
                subscription.getPlan().code,
                if (scheduledPlan == null) null else scheduledPlan.code,
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount,
                subscription.periodTokenAmount,
                subscription.periodTokenRemaining,
                subscription.currentPeriodEnd,
                oldNextPaymentId,
                preparedNextPayment
            )
        }

        fun toResponse(nextPaymentId: String?, nextPaymentScheduledAt: Instant?): ChangeSubscriptionPlanResponse {
            return ChangeSubscriptionPlanResponse(
                changeType,
                changedImmediately,
                scheduledForNextPeriod,
                currentPlanCode,
                scheduledPlanCode,
                paymentId,
                chargedAmount,
                currency,
                additionalTokenAmount,
                periodTokenAmount,
                periodTokenRemaining,
                currentPeriodEnd,
                nextPaymentId,
                nextPaymentScheduledAt
            )
        }

        companion object {
            fun changed(
                changeType: String?,
                changedImmediately: Boolean,
                scheduledForNextPeriod: Boolean,
                subscription: UserSubscription,
                paymentId: String?,
                chargedAmount: Long,
                currency: String?,
                additionalTokenAmount: Long
            ): AppliedPlanChange {
                return fromSubscription(
                    changeType,
                    changedImmediately,
                    scheduledForNextPeriod,
                    subscription,
                    paymentId,
                    chargedAmount,
                    currency,
                    additionalTokenAmount
                )
            }

            fun notChanged(
                changeType: String?,
                subscription: UserSubscription,
                paymentId: String?,
                chargedAmount: Long,
                currency: String?,
                additionalTokenAmount: Long
            ): AppliedPlanChange {
                return fromSubscription(
                    changeType,
                    false,
                    false,
                    subscription,
                    paymentId,
                    chargedAmount,
                    currency,
                    additionalTokenAmount
                )
            }

            private fun fromSubscription(
                changeType: String?,
                changedImmediately: Boolean,
                scheduledForNextPeriod: Boolean,
                subscription: UserSubscription,
                paymentId: String?,
                chargedAmount: Long,
                currency: String?,
                additionalTokenAmount: Long
            ): AppliedPlanChange {
                val scheduledPlan = subscription.scheduledPlan
                return AppliedPlanChange(
                    changeType,
                    changedImmediately,
                    scheduledForNextPeriod,
                    subscription.id,
                    subscription.getPlan().code,
                    if (scheduledPlan == null) null else scheduledPlan.code,
                    paymentId,
                    chargedAmount,
                    currency,
                    additionalTokenAmount,
                    subscription.periodTokenAmount,
                    subscription.periodTokenRemaining,
                    subscription.currentPeriodEnd,
                    subscription.nextPaymentId,
                    null
                )
            }
        }
    }

    @kotlin.jvm.JvmRecord
    private data class PreparedNextPayment(
        val paymentId: String?,
        val billingKey: String?,
        val orderName: String?,
        val customer: PaymentCustomer?,
        val amount: Long,
        val currency: String?,
        val timeToPay: Instant?
    )

    companion object { private const val PROVIDER_PORTONE = "PORTONE" }
}
