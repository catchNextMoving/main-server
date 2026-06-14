package wcwdfu.weasel.payment.service;

import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.infra.PaymentProductRepository;

final class PaymentProducts {

    private PaymentProducts() {
    }

    static PaymentProduct subscriptionPlan(PaymentProductRepository paymentProductRepository, String planCode) {
        if (planCode == null || planCode.isBlank()) {
            throw new IllegalArgumentException("planCode is required.");
        }
        return paymentProductRepository.findByCode(planCode)
            .filter(PaymentProduct::isSubscriptionPlan)
            .orElseThrow(() -> new IllegalArgumentException("Subscription plan not found."));
    }
}
