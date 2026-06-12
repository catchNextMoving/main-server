package wcwdfu.weasel.payment.api.response;

import java.time.Instant;

public record StartSubscriptionResponse(
    boolean paid,
    boolean subscriptionActivated,
    String paymentId,
    String planCode,
    Integer billingAnchorDay,
    long periodTokenAmount,
    long periodTokenRemaining,
    Instant currentPeriodStart,
    Instant currentPeriodEnd,
    String nextPaymentId,
    Instant nextPaymentScheduledAt
) {
}
