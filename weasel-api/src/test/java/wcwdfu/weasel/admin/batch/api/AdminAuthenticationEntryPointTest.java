package wcwdfu.weasel.admin.batch.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import tools.jackson.databind.json.JsonMapper;

class AdminAuthenticationEntryPointTest {

    @Test
    void unauthenticatedAdminEntryPointReturnsJsonContract() throws Exception {
        JsonMapper objectMapper = JsonMapper.builder().build();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("GET");
        request.setRequestURI("/api/v1/admin/batch/binance/runs");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new AdminAuthenticationEntryPoint(objectMapper).commence(
            request,
            response,
            mock(AuthenticationException.class)
        );

        var body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(body.get("code").asString()).isEqualTo("ADMIN_AUTHENTICATION_REQUIRED");
        assertThat(body.get("message").asString()).isEqualTo("로그인이 필요합니다.");
        assertThat(body.get("details").isObject()).isTrue();
    }
}
