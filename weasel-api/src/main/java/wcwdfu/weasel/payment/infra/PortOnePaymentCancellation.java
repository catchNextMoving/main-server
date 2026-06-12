package wcwdfu.weasel.payment.infra;

import java.time.Instant;

public record PortOnePaymentCancellation(
    String cancellationId,
    String status,
    Instant cancelledAt,
    String failureReason
) {

    public boolean isSucceeded() {
        return "SUCCEEDED".equals(status);
    }

    public boolean isRequested() {
        return "REQUESTED".equals(status);
    }
}
