package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

class ChartSearchClarificationContractTest {

    @Test
    void normalizesLegacyMissingFieldAliasesToThePublicContract() {
        assertThat(ChartSearchClarificationContract.normalizeMissingFields(List.of(
            "symbol",
            "interval",
            "timeframe",
            "assetClass",
            "instrument_type",
            "productForm",
            "date_range",
            "image"
        ))).containsExactly(
            "symbol",
            "timeframe",
            "asset_class",
            "instrument_type",
            "product_form",
            "image"
        );
    }

    @Test
    void rejectsUnknownPublicMissingFieldCodes() {
        assertThatThrownBy(() -> ChartSearchClarificationContract.normalizeMissingFields(List.of("date")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Unsupported search clarification field: date");
    }

    @Test
    void exposesWarningCodesWithoutSearchEngineMessages() {
        List<Map<String, Object>> warnings = ChartSearchClarificationContract.warningCodes(
            List.of(
                new SearchEngineSearchResponse.Warning("low_metadata_confidence", "Internal detail."),
                new SearchEngineSearchResponse.Warning("missing_symbol", "Legacy detail."),
                new SearchEngineSearchResponse.Warning("missing_chart_metadata", "Do not display this.")
            ),
            ChartSearchClarificationContract.MISSING_CHART_METADATA
        );

        assertThat(warnings).containsExactly(
            Map.of("code", "low_metadata_confidence"),
            Map.of("code", "missing_chart_metadata")
        );
    }
}
