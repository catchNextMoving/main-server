package wcwdfu.weasel.search.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class SearchEnginePropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withUserConfiguration(SearchEnginePropertiesTest.TestConfiguration.class)
        .withPropertyValues(
            "app.search-engine.base-url=http://localhost:8000",
            "app.search-engine.timeout-seconds=60"
        );

    @Test
    void acceptsConfiguredBaseUrlAndTimeouts() {
        SearchEngineProperties properties = new SearchEngineProperties(" http://localhost:8000 ", 5, 60);

        assertThat(properties.baseUrl()).isEqualTo("http://localhost:8000");
        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void defaultsConnectTimeoutToFiveSeconds() {
        contextRunner.run(context -> assertThat(context.getBean(SearchEngineProperties.class).connectTimeout())
            .isEqualTo(Duration.ofSeconds(5)));
    }

    @Test
    void applicationContextRejectsNonPositiveConnectTimeout() {
        contextRunner
            .withPropertyValues("app.search-engine.connect-timeout-seconds=-1")
            .run(context -> assertThat(context.getStartupFailure())
                .hasRootCauseMessage("Search engine connect timeout must be positive."));
    }

    @Test
    void rejectsBlankBaseUrl() {
        assertThatThrownBy(() -> new SearchEngineProperties(" ", 5, 60))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Search engine base URL");
    }

    @Test
    void rejectsNonPositiveConnectTimeout() {
        assertThatThrownBy(() -> new SearchEngineProperties("http://localhost:8000", 0, 60))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Search engine connect timeout");
    }

    @Test
    void rejectsNonPositiveReadTimeout() {
        assertThatThrownBy(() -> new SearchEngineProperties("http://localhost:8000", 5, 0))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Search engine read timeout");
    }

    @Configuration(proxyBeanMethods = false)
    @Import(SearchEngineProperties.class)
    static class TestConfiguration {
    }
}
