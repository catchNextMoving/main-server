package wcwdfu.weasel.payment.api.request;

public record RefundOneTimePaymentRequest(
    String paymentId,
    String reason
) {
}
