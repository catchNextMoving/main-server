package wcwdfu.weasel.payment.infra;

import java.time.Instant;

public record PortOneScheduledPayment(
    String paymentId,
    Instant timeToPay
) {
}
