package wcwdfu.weasel.global.config;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FrontendProperties {

    private final String baseUrl;

    public FrontendProperties(@Value("${app.frontend.base-url}") String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("Frontend base URL is not configured.");
        }
        this.baseUrl = stripTrailingSlashes(baseUrl.trim());
    }

    public String baseUrl() {
        return baseUrl;
    }

    public List<String> allowedOrigins() {
        return List.of(baseUrl);
    }

    private String stripTrailingSlashes(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.isBlank()) {
            throw new IllegalStateException("Frontend base URL is not configured.");
        }
        return result;
    }
}
