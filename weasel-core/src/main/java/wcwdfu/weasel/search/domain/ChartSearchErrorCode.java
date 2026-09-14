package wcwdfu.weasel.search.domain;

public enum ChartSearchErrorCode {
    SEARCH_CAPACITY_EXCEEDED,
    SEARCH_ENGINE_UNAVAILABLE,
    SEARCH_ENGINE_TIMEOUT,
    IMAGE_ANALYSIS_FAILED,
    PATTERN_EXTRACTION_FAILED,
    INVALID_REQUEST,
    UNKNOWN_SEARCH_ERROR;

    public static ChartSearchErrorCode from(String code) {
        if (code == null || code.isBlank()) return UNKNOWN_SEARCH_ERROR;
        try {
            return valueOf(code);
        } catch (IllegalArgumentException exception) {
            return UNKNOWN_SEARCH_ERROR;
        }
    }
}
