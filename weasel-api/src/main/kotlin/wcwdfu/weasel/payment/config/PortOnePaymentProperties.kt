package wcwdfu.weasel.payment.config

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class PortOnePaymentProperties(
    @param:Value("\${portone.api-secret:}") private val apiSecret: String,
    @param:Value("\${portone.store-id:}") private val storeId: String,
    @param:Value("\${portone.payment.kg-inicis.one-time-channel-key:}") private val oneTimePaymentChannelKey: String,
    @param:Value("\${portone.payment.kg-inicis.billing-channel-key:}") private val billingPaymentChannelKey: String
) {
    fun apiSecret(): String { return apiSecret }

    fun storeId(): String { return storeId }

    fun oneTimePaymentChannelKey(): String { return oneTimePaymentChannelKey }

    fun billingPaymentChannelKey(): String { return billingPaymentChannelKey }

    fun validateReady() {
        check(
            !(apiSecret.isJavaBlank()
                    || storeId.isJavaBlank()
                    || oneTimePaymentChannelKey.isJavaBlank()
                    || billingPaymentChannelKey.isJavaBlank())
        ) { "PortOne payment properties are not configured." }
    }
}
