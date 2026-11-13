package wcwdfu.weasel.search.config

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.ContextConsumer
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import java.time.Duration

class SearchEnginePropertiesTest {
    private val contextRunner = ApplicationContextRunner()
        .withUserConfiguration(TestConfiguration::class.java)
        .withPropertyValues(
            "app.search-engine.base-url=http://localhost:8000",
            "app.search-engine.timeout-seconds=60"
        )

    @Test
    fun acceptsConfiguredBaseUrlAndTimeouts() {
        val properties = SearchEngineProperties(" http://localhost:8000 ", 5, 60)

        Assertions.assertThat(properties.baseUrl()).isEqualTo("http://localhost:8000")
        Assertions.assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(5))
        Assertions.assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(60))
    }

    @Test
    fun defaultsConnectTimeoutToFiveSeconds() {
        contextRunner.run(ContextConsumer { context: AssertableApplicationContext ->
            Assertions.assertThat(
                context.getBean<SearchEngineProperties>(SearchEngineProperties::class.java).connectTimeout()
            )
                .isEqualTo(Duration.ofSeconds(5))
        })
    }

    @Test
    fun applicationContextRejectsNonPositiveConnectTimeout() {
        contextRunner
            .withPropertyValues("app.search-engine.connect-timeout-seconds=-1")
            .run(ContextConsumer { context: AssertableApplicationContext ->
                Assertions.assertThat<Throwable?>(context.getStartupFailure())
                    .hasRootCauseMessage("Search engine connect timeout must be positive.")
            })
    }

    @Test
    fun rejectsBlankBaseUrl() {
        Assertions.assertThatThrownBy(ThrowingCallable { SearchEngineProperties(" ", 5, 60) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Search engine base URL")
    }

    @Test
    fun rejectsNonPositiveConnectTimeout() {
        Assertions.assertThatThrownBy(ThrowingCallable { SearchEngineProperties("http://localhost:8000", 0, 60) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Search engine connect timeout")
    }

    @Test
    fun rejectsNonPositiveReadTimeout() {
        Assertions.assertThatThrownBy(ThrowingCallable { SearchEngineProperties("http://localhost:8000", 5, 0) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Search engine read timeout")
    }

    @Configuration(proxyBeanMethods = false)
    @Import(SearchEngineProperties::class)
    class TestConfiguration
}
