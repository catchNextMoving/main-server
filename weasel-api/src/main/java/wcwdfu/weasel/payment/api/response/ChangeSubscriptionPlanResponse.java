package wcwdfu.weasel.payment.api.response;

import java.time.Instant;

public record ChangeSubscriptionPlanResponse(
    String changeType,
    boolean changedImmediately,
    boolean scheduledForNextPeriod,
    String currentPlanCode,
    String scheduledPlanCode,
    String paymentId,
    long chargedAmount,
    String currency,
    long additionalTokenAmount,
    long periodTokenAmount,
    long periodTokenRemaining,
    Instant currentPeriodEnd,
    String nextPaymentId,
    Instant nextPaymentScheduledAt
) {
}
