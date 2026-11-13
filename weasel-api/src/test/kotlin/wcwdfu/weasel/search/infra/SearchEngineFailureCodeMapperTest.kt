package wcwdfu.weasel.search.infra

import org.assertj.core.api.Assertions
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import wcwdfu.weasel.search.domain.ChartSearchErrorCode

class SearchEngineFailureCodeMapperTest {
    @ParameterizedTest
    @CsvSource(
        "failed, candidate_search_failed, SEARCH_ENGINE_UNAVAILABLE",
        "failed, market_data_lookup_failed, SEARCH_ENGINE_UNAVAILABLE",
        "failed, market_symbol_lookup_failed, SEARCH_ENGINE_UNAVAILABLE",
        "failed, search_intent_interpretation_failed, SEARCH_ENGINE_UNAVAILABLE",
        "failed, image_validation_failed, IMAGE_ANALYSIS_FAILED",
        "failed, low_image_quality, IMAGE_ANALYSIS_FAILED",
        "failed, metadata_extraction_failed, IMAGE_ANALYSIS_FAILED",
        "failed, image_candle_extraction_failed, PATTERN_EXTRACTION_FAILED",
        "failed, image_tail_patch_failed, PATTERN_EXTRACTION_FAILED",
        "invalid_request, invalid_search_option, INVALID_REQUEST",
        "failed, invalid_search_option, INVALID_REQUEST",
        "failed, unsupported_symbol, INVALID_REQUEST",
        "failed, ranking_failed, UNKNOWN_SEARCH_ERROR",
        "failed, completely_unknown_failure, UNKNOWN_SEARCH_ERROR"
    )
    fun mapsStructuredResponseCodes(
        responseStatus: String?,
        warningCode: String?,
        expected: ChartSearchErrorCode?
    ) {
        Assertions.assertThat<ChartSearchErrorCode?>(
            SearchEngineFailureCodeMapper.fromResponse(
                responseStatus,
                warningCode
            )
        )
            .isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["account_tier_restricted", "db_ohlcv_not_found", "db_ohlcv_partial_coverage", "db_ohlcv_recent_lag", "development_adapter", "feature_table_not_found", "image_extracted_fallback", "image_replacement_required", "image_tail_patched", "low_candidate_count", "low_metadata_confidence", "low_search_intent_confidence", "missing_chart_metadata", "partial_date_range", "unsupported_search_intent"
        ]
    )
    fun nonTerminalWarningsDoNotBecomeAUserFacingFailureCategory(warningCode: String?) {
        Assertions.assertThat<ChartSearchErrorCode?>(SearchEngineFailureCodeMapper.fromResponse("failed", warningCode))
            .isEqualTo(ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR)
    }

    @ParameterizedTest
    @CsvSource(
        "REQUEST_IN_PROGRESS, SEARCH_ENGINE_TIMEOUT",
        "IDEMPOTENCY_STORE_UNAVAILABLE, SEARCH_ENGINE_UNAVAILABLE",
        "ACCOUNT_TIER_CONTEXT_MISSING, UNKNOWN_SEARCH_ERROR",
        "ACCOUNT_TIER_MISMATCH, UNKNOWN_SEARCH_ERROR",
        "CONTEXT_SCHEMA_VERSION_MISMATCH, UNKNOWN_SEARCH_ERROR",
        "FEATURE_VERSION_MISMATCH, UNKNOWN_SEARCH_ERROR",
        "IDEMPOTENCY_KEY_REQUIRED, UNKNOWN_SEARCH_ERROR",
        "IDEMPOTENCY_KEY_REUSED, UNKNOWN_SEARCH_ERROR",
        "INVALID_IDEMPOTENCY_KEY, UNKNOWN_SEARCH_ERROR",
        "SEARCH_OPTIONS_MISMATCH, UNKNOWN_SEARCH_ERROR",
        "NEW_MACHINE_CODE, UNKNOWN_SEARCH_ERROR"
    )
    fun mapsProgressiveHttpMachineCodes(machineCode: String, expected: ChartSearchErrorCode?) {
        Assertions.assertThat<ChartSearchErrorCode?>(SearchEngineFailureCodeMapper.fromMachineCode(machineCode))
            .isEqualTo(expected)
    }
}
