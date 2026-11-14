package wcwdfu.weasel.search.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse

class ChartSearchClarificationContractTest {
    @Test
    fun normalizesLegacyMissingFieldAliasesToThePublicContract() {
        Assertions.assertThat<String?>(
            ChartSearchClarificationContract.normalizeMissingFields(
                mutableListOf<String>(
                    "symbol",
                    "interval",
                    "timeframe",
                    "assetClass",
                    "instrument_type",
                    "productForm",
                    "date_range",
                    "image"
                )
            )
        ).containsExactly(
            "symbol",
            "timeframe",
            "asset_class",
            "instrument_type",
            "product_form",
            "image"
        )
    }

    @Test
    fun rejectsUnknownPublicMissingFieldCodes() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            ChartSearchClarificationContract.normalizeMissingFields(
                mutableListOf<String>("date")
            )
        })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Unsupported search clarification field: date")
    }

    @Test
    fun exposesWarningCodesWithoutSearchEngineMessages() {
        val warnings = ChartSearchClarificationContract.warningCodes(
            java.util.List.of<SearchEngineSearchResponse.Warning>(
                SearchEngineSearchResponse.Warning("low_metadata_confidence", "Internal detail."),
                SearchEngineSearchResponse.Warning("missing_symbol", "Legacy detail."),
                SearchEngineSearchResponse.Warning("missing_chart_metadata", "Do not display this.")
            ),
            ChartSearchClarificationContract.MISSING_CHART_METADATA
        )

        Assertions.assertThat<MutableMap<String, Any?>?>(warnings).containsExactly(
            java.util.Map.of<String, Any?>("code", "low_metadata_confidence"),
            java.util.Map.of<String, Any?>("code", "missing_chart_metadata")
        )
    }
}
