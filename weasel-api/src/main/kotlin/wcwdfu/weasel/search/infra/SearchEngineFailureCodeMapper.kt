package wcwdfu.weasel.search.infra

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.search.domain.ChartSearchErrorCode

object SearchEngineFailureCodeMapper {
    fun fromResponse(responseStatus: String?, warningCode: String?): ChartSearchErrorCode {
        if ("invalid_request" == responseStatus) return ChartSearchErrorCode.INVALID_REQUEST
        if (warningCode == null || warningCode.isJavaBlank()) return ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR

        return when (warningCode) {
            "candidate_search_failed", "market_data_lookup_failed", "market_symbol_lookup_failed", "search_intent_interpretation_failed" -> ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE
            "image_validation_failed", "low_image_quality", "metadata_extraction_failed" -> ChartSearchErrorCode.IMAGE_ANALYSIS_FAILED
            "image_candle_extraction_failed", "image_tail_patch_failed" -> ChartSearchErrorCode.PATTERN_EXTRACTION_FAILED
            "invalid_search_option", "unsupported_symbol" -> ChartSearchErrorCode.INVALID_REQUEST
            "ranking_failed" -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR
            else -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR
        }
    }

    fun fromMachineCode(machineCode: String): ChartSearchErrorCode {
        return when (machineCode) {
            "REQUEST_IN_PROGRESS" -> ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT
            "IDEMPOTENCY_STORE_UNAVAILABLE" -> ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE
            "ACCOUNT_TIER_CONTEXT_MISSING", "ACCOUNT_TIER_MISMATCH", "CONTEXT_SCHEMA_VERSION_MISMATCH", "FEATURE_VERSION_MISMATCH", "IDEMPOTENCY_KEY_REQUIRED", "IDEMPOTENCY_KEY_REUSED", "INVALID_IDEMPOTENCY_KEY", "SEARCH_OPTIONS_MISMATCH" -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR
            else -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR
        }
    }
}
