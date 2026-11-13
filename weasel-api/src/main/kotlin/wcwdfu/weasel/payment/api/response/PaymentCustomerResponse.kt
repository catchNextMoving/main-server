package wcwdfu.weasel.payment.api.response

import wcwdfu.weasel.payment.domain.PaymentCustomer

@kotlin.jvm.JvmRecord
data class PaymentCustomerResponse(
    val customerId: String?,
    val fullName: String?,
    val phoneNumber: String?,
    val email: String?
) {
    companion object {
        fun from(customer: PaymentCustomer): PaymentCustomerResponse {
            return PaymentCustomerResponse(
                customer.id,
                customer.fullName,
                customer.phoneNumber,
                customer.email
            )
        }
    }
}
