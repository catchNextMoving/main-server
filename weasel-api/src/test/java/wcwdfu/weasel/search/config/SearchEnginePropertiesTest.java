package wcwdfu.weasel.search.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class SearchEnginePropertiesTest {

    @Test
    void acceptsConfiguredBaseUrlAndTimeout() {
        SearchEngineProperties properties = new SearchEngineProperties(" http://localhost:8000 ", 60);

        assertThat(properties.baseUrl()).isEqualTo("http://localhost:8000");
        assertThat(properties.timeout()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void rejectsBlankBaseUrl() {
        assertThatThrownBy(() -> new SearchEngineProperties(" ", 60))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Search engine base URL");
    }

    @Test
    void rejectsNonPositiveTimeout() {
        assertThatThrownBy(() -> new SearchEngineProperties("http://localhost:8000", 0))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Search engine timeout");
    }
}
