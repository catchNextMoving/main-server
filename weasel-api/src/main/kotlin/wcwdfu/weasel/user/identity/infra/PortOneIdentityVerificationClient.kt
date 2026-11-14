package wcwdfu.weasel.user.identity.infra

import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriBuilder
import tools.jackson.databind.JsonNode
import wcwdfu.weasel.user.identity.config.PortOneProperties
import java.util.function.Function

@Component
class PortOneIdentityVerificationClient(private val properties: PortOneProperties) {
    private val restClient: RestClient

    init {
        this.restClient = RestClient.builder()
            .baseUrl(BASE_URL)
            .defaultHeader(HttpHeaders.CONTENT_TYPE, "application/json")
            .build()
    }

    fun getIdentityVerification(identityVerificationId: String): JsonNode? {
        properties.validateReady()
        return restClient.get()
            .uri(Function { uriBuilder: UriBuilder ->
                uriBuilder
                    .path("/identity-verifications/")
                    .pathSegment(identityVerificationId)
                    .queryParam("storeId", properties.storeId())
                    .build()
            }
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .retrieve()
            .body<JsonNode>(JsonNode::class.java)
    }

    companion object { private const val BASE_URL = "https://api.portone.io" }
}
