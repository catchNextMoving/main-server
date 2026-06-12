package wcwdfu.weasel.payment.api.response;

import java.time.Instant;

public record CancelSubscriptionResponse(
    boolean canceled,
    String planCode,
    Instant currentPeriodEnd
) {
}
