package wcwdfu.weasel.payment.infra;

import java.time.Instant;

public record PortOnePayment(
    String paymentId,
    String status,
    long amount,
    String currency,
    Instant paidAt,
    String cancellationId,
    Instant cancelledAt
) {

    public boolean isPaid() {
        return "PAID".equals(status);
    }

    public boolean isCancelled() {
        return "CANCELLED".equals(status)
            || "CANCELED".equals(status)
            || "REFUNDED".equals(status)
            || cancellationId != null;
    }
}
