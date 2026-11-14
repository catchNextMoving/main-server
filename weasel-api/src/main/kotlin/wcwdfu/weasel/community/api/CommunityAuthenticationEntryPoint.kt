package wcwdfu.weasel.community.api

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.api.response.CommunityErrorResponse
import wcwdfu.weasel.community.api.response.CommunityFieldError
import java.io.IOException

@Component
class CommunityAuthenticationEntryPoint(private val objectMapper: ObjectMapper) : AuthenticationEntryPoint {
    @kotlin.Throws(IOException::class)
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException
    ) {
        val traceId = CommunityTraceIds.resolve(request)
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)
        response.setContentType(MediaType.APPLICATION_JSON_VALUE)
        response.setCharacterEncoding("UTF-8")
        response.setHeader("X-Request-Id", traceId)
        objectMapper.writeValue(
            response.getOutputStream(), CommunityErrorResponse(
                "COMMUNITY_AUTHENTICATION_REQUIRED",
                "로그인이 필요합니다.",
                mutableListOf<CommunityFieldError>(),
                traceId
            )
        )
    }
}
