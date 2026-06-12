package wcwdfu.weasel.payment.api.response;

import java.time.Instant;

public record ConfirmOneTimePaymentResponse(
    boolean paid,
    boolean tokenGranted,
    String paymentId,
    long tokenBalance,
    long grantedTokenAmount,
    Instant tokenExpiresAt
) {
}
