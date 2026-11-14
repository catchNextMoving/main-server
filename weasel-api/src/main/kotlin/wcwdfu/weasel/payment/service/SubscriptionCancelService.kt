package wcwdfu.weasel.payment.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.api.response.CancelSubscriptionResponse
import wcwdfu.weasel.payment.domain.SubscriptionStatus
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.UserSubscriptionRepository
import wcwdfu.weasel.user.account.service.UserAccountService
import java.util.function.Supplier

@Service
class SubscriptionCancelService(
    private val portOnePaymentClient: PortOnePaymentClient,
    private val userAccountService: UserAccountService,
    private val subscriptionRepository: UserSubscriptionRepository,
    private val transactionTemplate: TransactionTemplate
) {
    fun cancel(googleSub: String?): CancelSubscriptionResponse? {
        val target: CancelTarget? =
            transactionTemplate.execute<CancelTarget?>(TransactionCallback { status: TransactionStatus ->
                findCancelTarget(googleSub)
            })
        if (target!!.nextPaymentId != null && !target.nextPaymentId.isJavaBlank()) {
            portOnePaymentClient.cancelScheduledPayment(target.nextPaymentId)
        }
        return transactionTemplate.execute<CancelSubscriptionResponse?>(TransactionCallback { status: TransactionStatus ->
            markCanceled(
                googleSub
            )
        })
    }

    private fun findCancelTarget(googleSub: String?): CancelTarget {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val subscription = subscriptionRepository.findByUserAccountIdAndStatus(
            user.id,
            SubscriptionStatus.ACTIVE
        )
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Active subscription not found.") })
        return CancelTarget(subscription.nextPaymentId)
    }

    private fun markCanceled(googleSub: String?): CancelSubscriptionResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val subscription = subscriptionRepository.findByUserAccountIdAndStatus(
            user.id,
            SubscriptionStatus.ACTIVE
        )
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Active subscription not found.") })
        subscription.cancelAtPeriodEnd(null)
        return CancelSubscriptionResponse(
            true,
            subscription.getPlan().code,
            subscription.currentPeriodEnd
        )
    }

    @kotlin.jvm.JvmRecord
    private data class CancelTarget(
        val nextPaymentId: String?
    )
}
