package wcwdfu.weasel.search.domain

import wcwdfu.weasel.common.text.isJavaBlank

enum class ChartSearchErrorCode {
    SEARCH_CAPACITY_EXCEEDED,
    SEARCH_ENGINE_UNAVAILABLE,
    SEARCH_ENGINE_TIMEOUT,
    IMAGE_ANALYSIS_FAILED,
    PATTERN_EXTRACTION_FAILED,
    INVALID_REQUEST,
    UNKNOWN_SEARCH_ERROR;

    companion object {
        fun from(code: String?): ChartSearchErrorCode {
            if (code == null || code.isJavaBlank()) return ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR
            try { return valueOf(code) } catch (exception: IllegalArgumentException) {
                return ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR
            }
        }
    }
}
