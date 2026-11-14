package wcwdfu.weasel.payment.api.request

@kotlin.jvm.JvmRecord
data class PrepareOneTimePaymentRequest(
    val productCode: String?,
    val tokenExpirationAgreed: Boolean?,
    val refundPolicyAgreed: Boolean?,
    val immediateSupplyAgreed: Boolean?
)
