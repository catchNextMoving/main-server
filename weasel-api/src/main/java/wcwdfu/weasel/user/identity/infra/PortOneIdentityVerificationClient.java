package wcwdfu.weasel.user.identity.infra;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import wcwdfu.weasel.user.identity.config.PortOneProperties;

@Component
public class PortOneIdentityVerificationClient {

    private static final String BASE_URL = "https://api.portone.io";

    private final RestClient restClient;
    private final PortOneProperties properties;

    public PortOneIdentityVerificationClient(PortOneProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.builder()
            .baseUrl(BASE_URL)
            .defaultHeader(HttpHeaders.CONTENT_TYPE, "application/json")
            .build();
    }

    public JsonNode getIdentityVerification(String identityVerificationId) {
        properties.validateReady();
        return restClient.get()
            .uri(uriBuilder -> uriBuilder
                .path("/identity-verifications/")
                .pathSegment(identityVerificationId)
                .queryParam("storeId", properties.storeId())
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .retrieve()
            .body(JsonNode.class);
    }
}
