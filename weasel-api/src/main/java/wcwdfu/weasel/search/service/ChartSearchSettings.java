package wcwdfu.weasel.search.service;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchProductFormScope;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;

record ChartSearchSettings(
    int resultLimit,
    int resultOffset,
    String searchProfile,
    ChartSearchTimeframeMode timeframeMode,
    ChartSearchSymbolMode symbolMode,
    ChartSearchAssetScope assetScope,
    ChartSearchInstrumentTypeScope instrumentTypeScope,
    ChartSearchProductFormScope productFormScope,
    String searchEngineVersion,
    Map<String, Object> sourceChart
) {

    private static final int DEFAULT_RESULT_LIMIT = 20;
    private static final int DEFAULT_RESULT_OFFSET = 0;

    static ChartSearchSettings from(Map<String, Object> contentJson) {
        Map<String, Object> preferences = mapValue(
            value(contentJson, "searchPreferences"),
            "searchPreferences"
        );
        Map<String, Object> sourceChart = mapValue(value(contentJson, "sourceChart"), "sourceChart");
        int resultLimit = resultLimit(contentJson);
        int resultOffset = intValue(value(contentJson, "resultOffset"), DEFAULT_RESULT_OFFSET, "resultOffset");
        return new ChartSearchSettings(
            resultLimit,
            resultOffset,
            searchProfile(preferences.get("searchProfile")),
            timeframeMode(stringValue(preferences.get("timeframeMode"), "ANY_TIMEFRAME")),
            symbolMode(stringValue(preferences.get("symbolMode"), "ANY_SYMBOL")),
            assetScope(stringValue(preferences.get("assetScope"), "ANY_ASSET_CLASS")),
            instrumentTypeScope(stringValue(preferences.get("instrumentTypeScope"), "ANY")),
            productFormScope(stringValue(preferences.get("productFormScope"), "ANY")),
            searchEngineVersion(preferences.get("searchEngineVersion")),
            sourceChart
        );
    }

    ChartSearchSettings withSearchEngineVersion(String resolvedVersion) {
        return new ChartSearchSettings(
            resultLimit,
            resultOffset,
            searchProfile,
            timeframeMode,
            symbolMode,
            assetScope,
            instrumentTypeScope,
            productFormScope,
            resolvedVersion,
            sourceChart
        );
    }

    Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("resultLimit", resultLimit);
        json.put("resultOffset", resultOffset);
        json.put("searchProfile", searchProfile);
        json.put("timeframeMode", timeframeMode.name());
        json.put("symbolMode", symbolMode.name());
        json.put("assetScope", assetScope.name());
        json.put("instrumentTypeScope", instrumentTypeScope.name());
        json.put("productFormScope", productFormScope.name());
        if (searchEngineVersion != null) {
            json.put("searchEngineVersion", searchEngineVersion);
        }
        if (!sourceChart.isEmpty()) {
            json.put("sourceChart", sourceChart);
        }
        return json;
    }

    private static int resultLimit(Map<String, Object> contentJson) {
        Object value = value(contentJson, "resultLimit");
        if (contentJson != null && contentJson.containsKey("resultLimit") && value == null) {
            throw invalidSearchPreference("resultLimit must be 10, 20, or 30.", "resultLimit", value);
        }
        int limit = intValue(value, DEFAULT_RESULT_LIMIT, "resultLimit");
        if (limit != 10 && limit != 20 && limit != 30) {
            throw invalidSearchPreference("resultLimit must be 10, 20, or 30.", "resultLimit", value);
        }
        return limit;
    }

    private static String searchProfile(Object value) {
        String normalized = normalize(stringValue(value, "fixed_window"));
        return switch (normalized) {
            case "FIXED_WINDOW" -> "fixed_window";
            default -> throw invalidSearchPreference(
                "Unsupported searchProfile. Supported values: fixed_window.",
                "searchProfile",
                value
            );
        };
    }

    private static ChartSearchTimeframeMode timeframeMode(String value) {
        return switch (normalize(value)) {
            case "EXACT_TIMEFRAME" -> ChartSearchTimeframeMode.EXACT_TIMEFRAME;
            case "SAME_TIME_UNIT" -> ChartSearchTimeframeMode.SAME_TIME_UNIT;
            case "ANY_TIMEFRAME" -> ChartSearchTimeframeMode.ANY_TIMEFRAME;
            default -> throw invalidSearchPreference("Unsupported timeframeMode.", "timeframeMode", value);
        };
    }

    private static ChartSearchSymbolMode symbolMode(String value) {
        return switch (normalize(value)) {
            case "SAME_SYMBOL_ONLY" -> ChartSearchSymbolMode.SAME_SYMBOL_ONLY;
            case "ANY_SYMBOL" -> ChartSearchSymbolMode.ANY_SYMBOL;
            default -> throw invalidSearchPreference("Unsupported symbolMode.", "symbolMode", value);
        };
    }

    private static ChartSearchAssetScope assetScope(String value) {
        return switch (normalize(value)) {
            case "SAME_ASSET_CLASS" -> ChartSearchAssetScope.SAME_ASSET_CLASS;
            case "ANY_ASSET_CLASS" -> ChartSearchAssetScope.ANY_ASSET_CLASS;
            default -> throw invalidSearchPreference("Unsupported assetScope.", "assetScope", value);
        };
    }

    private static ChartSearchInstrumentTypeScope instrumentTypeScope(String value) {
        return switch (normalize(value)) {
            case "SAME_INSTRUMENT_TYPE" -> ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE;
            case "ANY" -> ChartSearchInstrumentTypeScope.ANY;
            default -> throw invalidSearchPreference(
                "Unsupported instrumentTypeScope.",
                "instrumentTypeScope",
                value
            );
        };
    }

    private static Object value(Map<String, Object> contentJson, String key) {
        return contentJson == null ? null : contentJson.get(key);
    }

    private static Map<String, Object> mapValue(Object value, String field) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    result.put(key, entry.getValue());
                }
            }
            return result;
        }
        throw invalidSearchPreference(field + " must be a JSON object.", field, value);
    }

    private static ChartSearchProductFormScope productFormScope(String value) {
        return switch (normalize(value)) {
            case "SAME_PRODUCT_FORM" -> ChartSearchProductFormScope.SAME_PRODUCT_FORM;
            case "ANY" -> ChartSearchProductFormScope.ANY;
            default -> throw invalidSearchPreference(
                "Unsupported productFormScope.",
                "productFormScope",
                value
            );
        };
    }

    private static String searchEngineVersion(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof String stringValue) || stringValue.isBlank()) {
            throw invalidSearchPreference(
                "searchEngineVersion must be a non-blank engine identifier.",
                "searchEngineVersion",
                value
            );
        }
        String normalized = stringValue.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9][a-z0-9._-]{0,79}")) {
            throw invalidSearchPreference(
                "searchEngineVersion contains unsupported characters.",
                "searchEngineVersion",
                value
            );
        }
        return normalized;
    }

    private static String stringValue(Object value, String defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof String stringValue && !stringValue.isBlank()) {
            return stringValue;
        }
        throw invalidSearchPreference("Search preference must be a string.", "searchPreferences", value);
    }

    private static Integer nullableIntValue(Object value, Integer defaultValue, String field) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        throw invalidSearchPreference(field + " must be a number or null.", field, value);
    }

    private static int intValue(Object value, int defaultValue, String field) {
        Integer nullable = nullableIntValue(value, defaultValue, field);
        if (nullable < 0) {
            throw invalidSearchPreference(field + " must be greater than or equal to zero.", field, value);
        }
        return nullable;
    }

    private static String normalize(String value) {
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static ChatApiException invalidSearchPreference(String message, String field, Object value) {
        return new ChatApiException(
            HttpStatus.BAD_REQUEST,
            "CHAT_SEARCH_INVALID_PREFERENCE",
            message,
            Map.of("field", field, "value", String.valueOf(value))
        );
    }
}
