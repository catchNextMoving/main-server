package wcwdfu.weasel.payment.api.request;

public record PrepareOneTimePaymentRequest(
    String productCode,
    boolean tokenExpirationAgreed,
    boolean refundPolicyAgreed,
    boolean immediateSupplyAgreed
) {
}
