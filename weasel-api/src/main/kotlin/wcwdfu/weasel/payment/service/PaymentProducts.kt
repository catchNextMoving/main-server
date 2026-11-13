package wcwdfu.weasel.payment.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.infra.PaymentProductRepository
import java.util.function.Predicate
import java.util.function.Supplier

object PaymentProducts {
    fun subscriptionPlan(paymentProductRepository: PaymentProductRepository, planCode: String?): PaymentProduct? {
        require(!(planCode == null || planCode.isJavaBlank())) { "planCode is required." }
        return paymentProductRepository.findByCode(planCode)
            .filter(Predicate { obj: PaymentProduct -> obj.isSubscriptionPlan })
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Subscription plan not found.") })
    }
}
