package wcwdfu.weasel.global.config

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class FrontendProperties(@Value("\${app.frontend.base-url}") baseUrl: String) {
    private val baseUrl: String

    init {
        check(!(baseUrl == null || baseUrl.isJavaBlank())) { "Frontend base URL is not configured." }
        this.baseUrl = stripTrailingSlashes(baseUrl.trim { it <= ' ' })
    }

    fun baseUrl(): String { return baseUrl }

    fun allowedOrigins(): MutableList<String> { return java.util.List.of<String>(baseUrl) }

    private fun stripTrailingSlashes(value: String): String {
        var result = value
        while (result.endsWith("/")) result = result.substring(0, result.length - 1)
        check(!result.isJavaBlank()) { "Frontend base URL is not configured." }
        return result
    }
}
