package wcwdfu.weasel.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class FrontendPropertiesTest {

    @Test
    void normalizesTrailingSlashes() {
        FrontendProperties properties = new FrontendProperties(" https://app.example.com/// ");

        assertThat(properties.baseUrl()).isEqualTo("https://app.example.com");
        assertThat(properties.allowedOrigins()).containsExactly("https://app.example.com");
    }

    @Test
    void rejectsBlankBaseUrl() {
        assertThatThrownBy(() -> new FrontendProperties(" "))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Frontend base URL");
    }
}
