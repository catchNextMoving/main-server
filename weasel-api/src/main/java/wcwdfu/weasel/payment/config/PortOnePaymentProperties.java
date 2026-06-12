package wcwdfu.weasel.payment.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PortOnePaymentProperties {

    private final String apiSecret;
    private final String storeId;
    private final String paymentChannelKey;

    public PortOnePaymentProperties(
        @Value("${portone.api-secret:}") String apiSecret,
        @Value("${portone.store-id:}") String storeId,
        @Value("${portone.payment.channel-key:}") String paymentChannelKey
    ) {
        this.apiSecret = apiSecret;
        this.storeId = storeId;
        this.paymentChannelKey = paymentChannelKey;
    }

    public String apiSecret() {
        return apiSecret;
    }

    public String storeId() {
        return storeId;
    }

    public String paymentChannelKey() {
        return paymentChannelKey;
    }

    public void validateReady() {
        if (apiSecret.isBlank() || storeId.isBlank() || paymentChannelKey.isBlank()) {
            throw new IllegalStateException("PortOne payment properties are not configured.");
        }
    }
}
