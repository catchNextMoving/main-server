package wcwdfu.weasel.payment.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.payment.api.response.CurrentSubscriptionResponse
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Clock
import java.util.function.Function
import java.util.function.Supplier

@Service
class SubscriptionQueryService(
    private val userAccountService: UserAccountService,
    private val subscriptionRepository: UserSubscriptionRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun current(googleSub: String?): CurrentSubscriptionResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        return subscriptionRepository.findCurrentByUserId(user.id)
            .map<CurrentSubscriptionResponse>(Function { subscription: UserSubscription ->
                this.toResponse(
                    subscription
                )
            })
            .orElseGet(Supplier { CurrentSubscriptionResponse.none() })
    }

    private fun toResponse(subscription: UserSubscription): CurrentSubscriptionResponse {
        val plan = subscription.getPlan()
        val scheduledPlan = subscription.scheduledPlan
        return CurrentSubscriptionResponse(
            true,
            subscription.hasAccessAt(clock.instant()),
            subscription.status!!.name,
            plan.code,
            plan.name,
            if (scheduledPlan == null) null else scheduledPlan.code,
            if (scheduledPlan == null) null else scheduledPlan.name,
            plan.priceAmount,
            plan.currency,
            plan.billingPeriodDays,
            subscription.billingAnchorDay,
            subscription.periodTokenAmount,
            subscription.periodTokenRemaining,
            plan.weeklyQuestionLimit,
            subscription.currentPeriodStart,
            subscription.currentPeriodEnd,
            subscription.canceledAt,
            subscription.nextPaymentId,
            subscription.nextPaymentScheduledAt
        )
    }
}
