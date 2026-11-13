package wcwdfu.weasel.global.config

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test

class FrontendPropertiesTest {
    @Test
    fun normalizesTrailingSlashes() {
        val properties = FrontendProperties(" https://app.example.com/// ")

        Assertions.assertThat(properties.baseUrl()).isEqualTo("https://app.example.com")
        Assertions.assertThat<String?>(properties.allowedOrigins()).containsExactly("https://app.example.com")
    }

    @Test
    fun rejectsBlankBaseUrl() {
        Assertions.assertThatThrownBy(ThrowingCallable { FrontendProperties(" ") })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Frontend base URL")
    }
}
