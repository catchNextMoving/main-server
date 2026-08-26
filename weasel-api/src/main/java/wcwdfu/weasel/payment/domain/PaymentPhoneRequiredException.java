package wcwdfu.weasel.payment.domain;

public class PaymentPhoneRequiredException extends RuntimeException {

    public PaymentPhoneRequiredException() {
        super("A contact phone number is required for payment.");
    }
}
