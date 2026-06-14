package wcwdfu.weasel.payment.api.request;

public record PrepareOneTimePaymentRequest(
    String productCode,
    Boolean tokenExpirationAgreed,
    Boolean refundPolicyAgreed,
    Boolean immediateSupplyAgreed
) {
}
