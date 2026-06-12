package wcwdfu.weasel.payment.api.response;

public record RefundOneTimePaymentResponse(
    boolean refundRequested,
    boolean refundSucceeded,
    String refundStatus,
    String paymentId,
    String cancellationId,
    long refundedAmount,
    String currency,
    long tokenBalance,
    String failureReason
) {
}
