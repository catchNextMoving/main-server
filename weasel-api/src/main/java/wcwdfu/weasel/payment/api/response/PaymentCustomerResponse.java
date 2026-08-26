package wcwdfu.weasel.payment.api.response;

import wcwdfu.weasel.payment.domain.PaymentCustomer;

public record PaymentCustomerResponse(
    String customerId,
    String fullName,
    String phoneNumber,
    String email
) {

    public static PaymentCustomerResponse from(PaymentCustomer customer) {
        return new PaymentCustomerResponse(
            customer.id(),
            customer.fullName(),
            customer.phoneNumber(),
            customer.email()
        );
    }
}
