package wcwdfu.weasel.payment.api.response;

public record PortOneWebhookResponse(
    boolean received,
    boolean duplicate,
    boolean processed,
    String eventId,
    String paymentId
) {
}
