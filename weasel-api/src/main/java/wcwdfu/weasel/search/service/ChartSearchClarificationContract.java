package wcwdfu.weasel.search.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

final class ChartSearchClarificationContract {

    static final String SEARCH_NEEDS_INPUT = "SEARCH_NEEDS_INPUT";
    static final String MISSING_CHART_METADATA = "missing_chart_metadata";
    static final String IMAGE_REPLACEMENT_REQUIRED = "image_replacement_required";

    private static final Set<String> LEGACY_MISSING_METADATA_WARNING_CODES = Set.of(
        "missing_symbol",
        "missing_interval",
        "missing_timeframe",
        "missing_asset_class",
        "missing_instrument_type",
        "missing_product_form",
        "missing_date_range",
        "missing_image"
    );

    private ChartSearchClarificationContract() {
    }

    static List<String> normalizeMissingFields(List<String> missingFields) {
        if (missingFields == null || missingFields.isEmpty()) return List.of();

        Set<String> normalized = new LinkedHashSet<>();
        for (String missingField : missingFields) normalized.add(normalizeMissingField(missingField));
        return List.copyOf(normalized);
    }

    static List<Map<String, Object>> warningCodes(
        List<SearchEngineSearchResponse.Warning> warnings,
        String requiredCode
    ) {
        Set<String> codes = new LinkedHashSet<>();
        if (warnings != null) {
            for (SearchEngineSearchResponse.Warning warning : warnings) {
                if (warning == null) continue;
                String code = normalizeBlankToNull(warning.code());
                if (code != null) codes.add(normalizeWarningCode(code, requiredCode));
            }
        }
        if (requiredCode != null) codes.add(requiredCode);

        List<Map<String, Object>> values = new ArrayList<>(codes.size());
        for (String code : codes) {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("code", code);
            values.add(value);
        }
        return List.copyOf(values);
    }

    private static String normalizeWarningCode(String code, String requiredCode) {
        if (MISSING_CHART_METADATA.equals(requiredCode)
            && LEGACY_MISSING_METADATA_WARNING_CODES.contains(code)) return MISSING_CHART_METADATA;
        return code;
    }

    private static String normalizeMissingField(String missingField) {
        String value = normalizeBlankToNull(missingField);
        if (value == null) throw new IllegalStateException("Search clarification field must not be blank.");

        return switch (value) {
            case "symbol" -> "symbol";
            case "interval", "timeframe" -> "timeframe";
            case "asset_class", "assetClass" -> "asset_class";
            case "instrument_type", "instrumentType" -> "instrument_type";
            case "product_form", "productForm" -> "product_form";
            case "image", "date_range", "dateRange" -> "image";
            default -> throw new IllegalStateException(
                "Unsupported search clarification field: " + value
            );
        };
    }

    private static String normalizeBlankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
