package wcwdfu.weasel.admin.batch.api

import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Error

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses
import java.io.IOException

@Component
class AdminAuthenticationEntryPoint(private val objectMapper: ObjectMapper) : AuthenticationEntryPoint {
    @kotlin.Throws(IOException::class)
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException
    ) {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)
        response.setContentType(MediaType.APPLICATION_JSON_VALUE)
        response.setCharacterEncoding("UTF-8")
        objectMapper.writeValue(
            response.getOutputStream(), AdminBatchResponses.Error(
                "ADMIN_AUTHENTICATION_REQUIRED",
                "로그인이 필요합니다.",
                java.util.Map.of<String, Any?>()
            )
        )
    }
}
