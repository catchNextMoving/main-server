package wcwdfu.weasel.payment.api.response;

public record PrepareOneTimePaymentResponse(
    String storeId,
    String channelKey,
    String paymentId,
    String orderName,
    long amount,
    String currency,
    String productCode,
    long tokenAmount,
    int tokenExpiresInDays,
    PaymentCustomerResponse customer
) {
}
