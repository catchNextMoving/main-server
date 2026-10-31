package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.ForwardedHeaderFilter;
import jakarta.servlet.http.HttpServletRequest;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.GuestSearchProperties;

class GuestSearchIdentityTest {
    @Test
    void issuesAnHttpOnlySecureCookieAndKeepsAnExistingIdentity() {
        var identity = identity("");
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        identity.initialize(request, response);
        assertThat(response.getHeader("Set-Cookie")).contains("WEASEL_GUEST=", "HttpOnly", "Secure", "SameSite=Lax", "Max-Age=86400");
        request.setCookies(new Cookie(GuestSearchIdentity.COOKIE_NAME, UUID.randomUUID().toString()));
        var next = new MockHttpServletResponse();
        identity.initialize(request, next);
        assertThat(next.getHeader("Set-Cookie")).isNull();
    }

    @Test
    void requiresAnInitializedUnambiguousCookie() {
        var identity = identity("");
        var request = new MockHttpServletRequest();
        assertThatThrownBy(() -> identity.resolve(request)).isInstanceOf(ChatApiException.class);
        request.setCookies(new Cookie(GuestSearchIdentity.COOKIE_NAME, "1-1-1-1-1"));
        assertThatThrownBy(() -> identity.resolve(request)).isInstanceOf(ChatApiException.class);
        request.setCookies(new Cookie(GuestSearchIdentity.COOKIE_NAME, UUID.randomUUID().toString()),
            new Cookie(GuestSearchIdentity.COOKIE_NAME, UUID.randomUUID().toString()));
        assertThatThrownBy(() -> identity.resolve(request)).isInstanceOf(ChatApiException.class);
    }

    @Test
    void doesNotTrustForwardedHeadersOrFrameworkRemoteAddressFromAnUntrustedPeer() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.10");
        request.addHeader("X-Forwarded-For", "198.51.100.99");
        var wrapped = new HttpServletRequestWrapper(request) {
            @Override public String getRemoteAddr() { return "198.51.100.99"; }
        };
        assertThat(identity("127.0.0.1/32").clientIp(wrapped)).isEqualTo("192.0.2.10");
    }

    @Test
    void walksTrustedProxiesFromTheRightAndIgnoresClientSuppliedPrefix() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "spoofed-prefix, 192.0.2.10, 10.1.2.3");
        assertThat(identity("127.0.0.1/32,10.0.0.0/8").clientIp(request)).isEqualTo("192.0.2.10");
    }

    @Test
    void normalizesIpv6AndNeverUsesHostNamesFromForwardedHeaders() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("::1");
        request.addHeader("X-Forwarded-For", "2001:db8::1");
        assertThat(identity("::1/128").clientIp(request)).isEqualTo("2001:db8:0:0:0:0:0:1");
        request.removeHeader("X-Forwarded-For");
        request.addHeader("X-Forwarded-For", "attacker.example");
        assertThatThrownBy(() -> identity("::1/128").clientIp(request)).isInstanceOf(ChatApiException.class);
    }

    @Test
    void readsTheOriginalPeerAndForwardedChainThroughTheRealFrameworkFilter() throws Exception {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "192.0.2.10");
        new ForwardedHeaderFilter().doFilter(request, new MockHttpServletResponse(), (wrapped, response) -> {
            var http = (HttpServletRequest) wrapped;
            assertThat(http.getRemoteAddr()).isEqualTo("192.0.2.10");
            assertThat(identity("").clientIp(http)).isEqualTo("127.0.0.1");
            assertThat(identity("127.0.0.1/32").clientIp(http)).isEqualTo("192.0.2.10");
        });
    }

    private GuestSearchIdentity identity(String proxies) {
        return new GuestSearchIdentity(new GuestSearchProperties(10, 10, 3600, 2, 120,
            "test", proxies, true, 8388608, 16000000));
    }
}
