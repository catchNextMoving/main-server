package wcwdfu.weasel.user.identity.config

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class PortOneProperties(
    @param:Value("\${portone.api-secret:}") private val apiSecret: String,
    @param:Value("\${portone.store-id:}") private val storeId: String,
    @param:Value("\${portone.identity.channel-key:}") private val identityChannelKey: String
) {
    fun apiSecret(): String { return apiSecret }

    fun storeId(): String { return storeId }

    fun identityChannelKey(): String { return identityChannelKey }

    fun validateReady() {
        check(!(apiSecret.isJavaBlank() || storeId.isJavaBlank() || identityChannelKey.isJavaBlank())) { "PortOne identity verification properties are not configured." }
    }
}
