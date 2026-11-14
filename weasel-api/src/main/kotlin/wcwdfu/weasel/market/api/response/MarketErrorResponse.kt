package wcwdfu.weasel.market.api.response

@kotlin.jvm.JvmRecord
data class MarketErrorResponse(
    val code: String?,
    val message: String?,
    val details: MutableMap<String, Any?>?
)
