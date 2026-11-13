package wcwdfu.weasel.search.service

import java.util.UUID

import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.web.filter.ForwardedHeaderFilter
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.GuestSearchProperties
import java.util.*

class GuestSearchIdentityTest {
    @Test
    fun issuesAnHttpOnlySecureCookieAndKeepsAnExistingIdentity() {
        val identity = identity("")
        val request = MockHttpServletRequest()
        val response = MockHttpServletResponse()
        identity.initialize(request, response)
        Assertions.assertThat(response.getHeader("Set-Cookie"))
            .contains("WEASEL_GUEST=", "HttpOnly", "Secure", "SameSite=Lax", "Max-Age=86400")
        request.setCookies(Cookie(GuestSearchIdentity.COOKIE_NAME, UUID.randomUUID().toString()))
        val next = MockHttpServletResponse()
        identity.initialize(request, next)
        Assertions.assertThat(next.getHeader("Set-Cookie")).isNull()
    }

    @Test
    fun requiresAnInitializedUnambiguousCookie() {
        val identity = identity("")
        val request = MockHttpServletRequest()
        Assertions.assertThatThrownBy(ThrowingCallable { identity.resolve(request) })
            .isInstanceOf(ChatApiException::class.java)
        request.setCookies(Cookie(GuestSearchIdentity.COOKIE_NAME, "1-1-1-1-1"))
        Assertions.assertThatThrownBy(ThrowingCallable { identity.resolve(request) })
            .isInstanceOf(ChatApiException::class.java)
        request.setCookies(
            Cookie(GuestSearchIdentity.COOKIE_NAME, UUID.randomUUID().toString()),
            Cookie(GuestSearchIdentity.COOKIE_NAME, UUID.randomUUID().toString())
        )
        Assertions.assertThatThrownBy(ThrowingCallable { identity.resolve(request) })
            .isInstanceOf(ChatApiException::class.java)
    }

    @Test
    fun doesNotTrustForwardedHeadersOrFrameworkRemoteAddressFromAnUntrustedPeer() {
        val request = MockHttpServletRequest()
        request.setRemoteAddr("192.0.2.10")
        request.addHeader("X-Forwarded-For", "198.51.100.99")
        val wrapped: HttpServletRequestWrapper = object : HttpServletRequestWrapper(request) {
            override fun getRemoteAddr(): String { return "198.51.100.99" }
        }
        Assertions.assertThat(identity("127.0.0.1/32").clientIp(wrapped)).isEqualTo("192.0.2.10")
    }

    @Test
    fun walksTrustedProxiesFromTheRightAndIgnoresClientSuppliedPrefix() {
        val request = MockHttpServletRequest()
        request.setRemoteAddr("127.0.0.1")
        request.addHeader("X-Forwarded-For", "spoofed-prefix, 192.0.2.10, 10.1.2.3")
        Assertions.assertThat(identity("127.0.0.1/32,10.0.0.0/8").clientIp(request)).isEqualTo("192.0.2.10")
    }

    @Test
    fun normalizesIpv6AndNeverUsesHostNamesFromForwardedHeaders() {
        val request = MockHttpServletRequest()
        request.setRemoteAddr("::1")
        request.addHeader("X-Forwarded-For", "2001:db8::1")
        Assertions.assertThat(identity("::1/128").clientIp(request)).isEqualTo("2001:db8:0:0:0:0:0:1")
        request.removeHeader("X-Forwarded-For")
        request.addHeader("X-Forwarded-For", "attacker.example")
        Assertions.assertThatThrownBy(ThrowingCallable { identity("::1/128").clientIp(request) })
            .isInstanceOf(ChatApiException::class.java)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun readsTheOriginalPeerAndForwardedChainThroughTheRealFrameworkFilter() {
        val request = MockHttpServletRequest()
        request.setRemoteAddr("127.0.0.1")
        request.addHeader("X-Forwarded-For", "192.0.2.10")
        ForwardedHeaderFilter().doFilter(
            request,
            MockHttpServletResponse(),
            FilterChain { wrapped: ServletRequest?, response: ServletResponse ->
                val http = wrapped as HttpServletRequest
                Assertions.assertThat(http.getRemoteAddr()).isEqualTo("192.0.2.10")
                Assertions.assertThat(identity("").clientIp(http)).isEqualTo("127.0.0.1")
                Assertions.assertThat(identity("127.0.0.1/32").clientIp(http)).isEqualTo("192.0.2.10")
            })
    }

    private fun identity(proxies: String?): GuestSearchIdentity {
        return GuestSearchIdentity(
            GuestSearchProperties(
                10, 10, 3600, 2, 120,
                "test", proxies, true, 8388608, 16000000
            )
        )
    }
}
