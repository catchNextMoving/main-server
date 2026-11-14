package wcwdfu.weasel.payment.domain

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.user.account.domain.UserAccount

@kotlin.jvm.JvmRecord
data class PaymentCustomer(
    val id: String?,
    val fullName: String?,
    val phoneNumber: String?,
    val email: String?
) {
    companion object {
        fun from(user: UserAccount): PaymentCustomer {
            if (user.contactPhoneE164 == null || user.contactPhoneE164!!.isJavaBlank()) {
                throw PaymentPhoneRequiredException()
            }
            return PaymentCustomer(
                user.googleSub,
                user.name,
                user.contactPhoneE164,
                user.email
            )
        }
    }
}
