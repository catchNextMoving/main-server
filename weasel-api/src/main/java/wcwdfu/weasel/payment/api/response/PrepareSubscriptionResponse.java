package wcwdfu.weasel.payment.api.response;

public record PrepareSubscriptionResponse(
    String storeId,
    String channelKey,
    String billingKeyMethod,
    String issueId,
    String issueName,
    String planCode,
    String planName,
    long amount,
    String currency,
    int billingPeriodDays,
    PaymentCustomerResponse customer
) {
}
