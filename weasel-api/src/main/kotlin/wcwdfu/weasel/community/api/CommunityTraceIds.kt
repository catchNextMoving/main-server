package wcwdfu.weasel.community.api

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.UUID

import jakarta.servlet.http.HttpServletRequest
import java.util.*

object CommunityTraceIds {
    val ATTRIBUTE: String = CommunityTraceIds::class.java.getName() + ".traceId"

    fun resolve(request: HttpServletRequest): String? {
        val existing = request.getAttribute(ATTRIBUTE)
        if (existing is String && !existing.isJavaBlank()) return existing
        val header = request.getHeader("X-Request-Id")
        val traceId: String? =
            if (header == null || header.isJavaBlank()) UUID.randomUUID().toString() else header.trim { it <= ' ' }
        request.setAttribute(ATTRIBUTE, traceId)
        return traceId
    }
}
