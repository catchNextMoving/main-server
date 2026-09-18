package wcwdfu.weasel.search.service;

import java.util.ArrayList;
import java.util.List;
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchSourceChart;
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest;

final class ChartSearchScopeMetadataValidator {

    private ChartSearchScopeMetadataValidator() {
    }

    static List<String> missingRequiredMetadata(
        SearchEngineSearchRequest request,
        ChartSearchInputPattern inputPattern
    ) {
        ChartSearchEffectiveOptions.Filters filters = request.searchOptions().filters();
        ChartSearchSourceChart sourceChart = inputPattern.sourceChart();
        List<String> missingFields = new ArrayList<>();
        addIfRequiredAndMissing(
            missingFields,
            "SAME_ASSET_CLASS".equals(filters.assetScope()),
            "asset_class",
            firstNonBlank(inputPattern.assetClass(), sourceChart == null ? null : sourceChart.assetClass())
        );
        addIfRequiredAndMissing(
            missingFields,
            "SAME_INSTRUMENT_TYPE".equals(filters.instrumentTypeScope()),
            "instrument_type",
            firstNonBlank(
                inputPattern.instrumentType(),
                sourceChart == null ? null : sourceChart.instrumentType()
            )
        );
        addIfRequiredAndMissing(
            missingFields,
            "SAME_PRODUCT_FORM".equals(filters.productFormScope()),
            "product_form",
            firstNonBlank(inputPattern.productForm(), sourceChart == null ? null : sourceChart.productForm())
        );
        return List.copyOf(missingFields);
    }

    private static void addIfRequiredAndMissing(
        List<String> missingFields,
        boolean required,
        String field,
        String value
    ) {
        if (required && value == null) {
            missingFields.add(field);
        }
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary;
        }
        return fallback == null || fallback.isBlank() ? null : fallback;
    }
}
