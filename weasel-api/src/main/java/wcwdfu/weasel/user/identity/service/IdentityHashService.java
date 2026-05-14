package wcwdfu.weasel.user.identity.service;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class IdentityHashService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final String hashSecret;

    public IdentityHashService(@Value("${app.identity.hash-secret:}") String hashSecret) {
        this.hashSecret = hashSecret;
    }

    public String hmacSha256(String value) {
        if (hashSecret.isBlank()) {
            throw new IllegalStateException("Identity hash secret is not configured.");
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(hashSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to hash identity value.", exception);
        }
    }
}
