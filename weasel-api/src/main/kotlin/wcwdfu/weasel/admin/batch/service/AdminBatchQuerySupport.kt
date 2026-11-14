package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination

object AdminBatchQuerySupport {
    fun pageRequest(page: Int, size: Int): PageRequest {
        if (page < 1) throw invalidRequest("page는 1 이상이어야 합니다.")
        if (size < 1 || size > 100) throw invalidRequest("size는 1 이상 100 이하여야 합니다.")
        return PageRequest.of(page - 1, size)
    }

    fun pagination(page: Page<*>, requestedPage: Int, requestedSize: Int): Pagination {
        return Pagination(requestedPage, requestedSize, page.getTotalElements(), page.getTotalPages())
    }

    fun requiredLowercase(name: String?, value: String?): String {
        val normalized = normalized(value)
        if (normalized == null) throw invalidRequest(name + "는 비어 있을 수 없습니다.")
        return normalized.lowercase()
    }

    fun requiredUppercase(name: String?, value: String?): String {
        val normalized = normalized(value)
        if (normalized == null) throw invalidRequest(name + "는 비어 있을 수 없습니다.")
        return normalized.uppercase()
    }

    fun normalized(value: String?): String? {
        return (if (value == null || value.isJavaBlank()) null else value.trim { it <= ' ' })
    }

    fun normalizedOrEmpty(value: String?): String {
        val normalized = normalized(value)
        return if (normalized == null) "" else normalized
    }

    fun invalidRequest(message: String?): AdminBatchApiException {
        return AdminBatchApiException(
            HttpStatus.BAD_REQUEST,
            "ADMIN_BATCH_INVALID_REQUEST",
            message
        )
    }
}
