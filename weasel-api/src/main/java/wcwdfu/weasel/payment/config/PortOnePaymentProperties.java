package wcwdfu.weasel.payment.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PortOnePaymentProperties {

    private final String apiSecret;
    private final String storeId;
    private final String oneTimePaymentChannelKey;
    private final String billingPaymentChannelKey;

    public PortOnePaymentProperties(
        @Value("${portone.api-secret:}") String apiSecret,
        @Value("${portone.store-id:}") String storeId,
        @Value("${portone.payment.kg-inicis.one-time-channel-key:}") String oneTimePaymentChannelKey,
        @Value("${portone.payment.kg-inicis.billing-channel-key:}") String billingPaymentChannelKey
    ) {
        this.apiSecret = apiSecret;
        this.storeId = storeId;
        this.oneTimePaymentChannelKey = oneTimePaymentChannelKey;
        this.billingPaymentChannelKey = billingPaymentChannelKey;
    }

    public String apiSecret() {
        return apiSecret;
    }

    public String storeId() {
        return storeId;
    }

    public String oneTimePaymentChannelKey() {
        return oneTimePaymentChannelKey;
    }

    public String billingPaymentChannelKey() {
        return billingPaymentChannelKey;
    }

    public void validateReady() {
        if (apiSecret.isBlank()
            || storeId.isBlank()
            || oneTimePaymentChannelKey.isBlank()
            || billingPaymentChannelKey.isBlank()) {
            throw new IllegalStateException("PortOne payment properties are not configured.");
        }
    }
}
