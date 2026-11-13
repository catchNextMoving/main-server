package wcwdfu.weasel.tradingjournal.api

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.io.IOException

@Component
class TradingJournalAuthenticationEntryPoint(private val objectMapper: ObjectMapper) : AuthenticationEntryPoint {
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
            response.getOutputStream(), TradingJournalResponses.Error(
                "TRADING_AUTHENTICATION_REQUIRED",
                "Authentication is required.",
                java.util.Map.of<String, Any?>()
            )
        )
    }
}
