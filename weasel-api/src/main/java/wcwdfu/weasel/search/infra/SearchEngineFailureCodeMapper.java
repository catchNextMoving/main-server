package wcwdfu.weasel.search.infra;

import wcwdfu.weasel.search.domain.ChartSearchErrorCode;

public final class SearchEngineFailureCodeMapper {

    private SearchEngineFailureCodeMapper() {
    }

    public static ChartSearchErrorCode fromResponse(String responseStatus, String warningCode) {
        if ("invalid_request".equals(responseStatus)) return ChartSearchErrorCode.INVALID_REQUEST;
        if (warningCode == null || warningCode.isBlank()) return ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR;

        return switch (warningCode) {
            case "candidate_search_failed",
                "market_data_lookup_failed",
                "market_symbol_lookup_failed",
                "search_intent_interpretation_failed" -> ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE;
            case "image_validation_failed",
                "low_image_quality",
                "metadata_extraction_failed" -> ChartSearchErrorCode.IMAGE_ANALYSIS_FAILED;
            case "image_candle_extraction_failed",
                "image_tail_patch_failed" -> ChartSearchErrorCode.PATTERN_EXTRACTION_FAILED;
            case "invalid_search_option",
                "unsupported_symbol" -> ChartSearchErrorCode.INVALID_REQUEST;
            case "ranking_failed" -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR;
            default -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR;
        };
    }

    public static ChartSearchErrorCode fromMachineCode(String machineCode) {
        return switch (machineCode) {
            case "REQUEST_IN_PROGRESS" -> ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT;
            case "IDEMPOTENCY_STORE_UNAVAILABLE" -> ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE;
            case "ACCOUNT_TIER_CONTEXT_MISSING",
                "ACCOUNT_TIER_MISMATCH",
                "CONTEXT_SCHEMA_VERSION_MISMATCH",
                "FEATURE_VERSION_MISMATCH",
                "IDEMPOTENCY_KEY_REQUIRED",
                "IDEMPOTENCY_KEY_REUSED",
                "INVALID_IDEMPOTENCY_KEY",
                "SEARCH_OPTIONS_MISMATCH" -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR;
            default -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR;
        };
    }
}
