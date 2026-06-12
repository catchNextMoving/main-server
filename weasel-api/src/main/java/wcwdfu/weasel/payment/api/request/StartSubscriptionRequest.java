package wcwdfu.weasel.payment.api.request;

public record StartSubscriptionRequest(
    String planCode,
    String billingKey
) {
}
