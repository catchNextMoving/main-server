package wcwdfu.weasel.user.identity.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PortOneProperties {

    private final String apiSecret;
    private final String storeId;
    private final String identityChannelKey;

    public PortOneProperties(
        @Value("${portone.api-secret:}") String apiSecret,
        @Value("${portone.store-id:}") String storeId,
        @Value("${portone.identity.channel-key:}") String identityChannelKey
    ) {
        this.apiSecret = apiSecret;
        this.storeId = storeId;
        this.identityChannelKey = identityChannelKey;
    }

    public String apiSecret() {
        return apiSecret;
    }

    public String storeId() {
        return storeId;
    }

    public String identityChannelKey() {
        return identityChannelKey;
    }

    public void validateReady() {
        if (apiSecret.isBlank() || storeId.isBlank() || identityChannelKey.isBlank()) {
            throw new IllegalStateException("PortOne identity verification properties are not configured.");
        }
    }
}
