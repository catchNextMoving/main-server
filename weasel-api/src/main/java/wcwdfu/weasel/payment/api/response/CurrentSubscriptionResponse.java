package wcwdfu.weasel.payment.api.response;

import java.time.Instant;

public record CurrentSubscriptionResponse(
    boolean subscribed,
    boolean accessActive,
    String status,
    String planCode,
    String planName,
    String scheduledPlanCode,
    String scheduledPlanName,
    long amount,
    String currency,
    Integer billingPeriodDays,
    Integer billingAnchorDay,
    long periodTokenAmount,
    long periodTokenRemaining,
    Integer weeklyQuestionLimit,
    Instant currentPeriodStart,
    Instant currentPeriodEnd,
    Instant canceledAt,
    String nextPaymentId,
    Instant nextPaymentScheduledAt
) {

    public static CurrentSubscriptionResponse none() {
        return new CurrentSubscriptionResponse(
            false,
            false,
            "NONE",
            null,
            null,
            null,
            null,
            0L,
            null,
            null,
            null,
            0L,
            0L,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }
}
