package wcwdfu.weasel.admin.batch.api

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.AuthenticationException
import tools.jackson.databind.json.JsonMapper

class AdminAuthenticationEntryPointTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun unauthenticatedAdminEntryPointReturnsJsonContract() {
        val objectMapper = JsonMapper.builder().build()
        val request = MockHttpServletRequest()
        request.setMethod("GET")
        request.setRequestURI("/api/v1/admin/batch/binance/runs")
        val response = MockHttpServletResponse()
        AdminAuthenticationEntryPoint(objectMapper).commence(
            request,
            response,
            Mockito.mock<AuthenticationException>(AuthenticationException::class.java)
        )

        val body = objectMapper.readTree(response.getContentAsByteArray())
        Assertions.assertThat(response.getStatus()).isEqualTo(401)
        Assertions.assertThat(response.getContentType()).startsWith("application/json")
        Assertions.assertThat(body.get("code").asString()).isEqualTo("ADMIN_AUTHENTICATION_REQUIRED")
        Assertions.assertThat(body.get("message").asString()).isEqualTo("로그인이 필요합니다.")
        Assertions.assertThat(body.get("details").isObject()).isTrue()
    }
}
