package wcwdfu.weasel.chat.api.request

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.chat.api.request.ChatContentJsonRequest.SearchPreferences

class ChatContentJsonRequestTest {
    @Test
    fun toMapShouldKeepSearchProfilePreference() {
        val request = ChatContentJsonRequest(
            20,
            0,
            SearchPreferences(
                "fixed_window",
                null,
                null,
                null,
                null
            )
        )

        Assertions.assertThat<String?, Any?>(request.toMap()).containsEntry("resultLimit", 20)
        Assertions.assertThat<String?, Any?>(request.toMap()).containsEntry("resultOffset", 0)
        Assertions.assertThat<String?, Any?>(request.toMap())
            .extractingByKey("searchPreferences")
            .isEqualTo(java.util.Map.of<String, String>("searchProfile", "fixed_window"))
    }

    @Test
    fun toMapShouldKeepProductFormScopeIndependentFromInstrumentTypeScope() {
        val request = ChatContentJsonRequest(
            20,
            0,
            SearchPreferences(
                "fixed_window",
                "ANY_TIMEFRAME",
                "ANY_SYMBOL",
                "ANY_ASSET_CLASS",
                "ANY",
                "SAME_PRODUCT_FORM"
            )
        )

        Assertions.assertThat<String?, Any?>(request.toMap())
            .extractingByKey("searchPreferences")
            .isEqualTo(
                java.util.Map.of<String, String>(
                    "searchProfile", "fixed_window",
                    "timeframeMode", "ANY_TIMEFRAME",
                    "symbolMode", "ANY_SYMBOL",
                    "assetScope", "ANY_ASSET_CLASS",
                    "instrumentTypeScope", "ANY",
                    "productFormScope", "SAME_PRODUCT_FORM"
                )
            )
    }

    @Test
    fun toMapShouldKeepExplicitSearchEngineVersion() {
        val request = ChatContentJsonRequest(
            20,
            0,
            SearchPreferences(
                "fixed_window",
                null,
                null,
                null,
                null,
                null,
                "v2"
            )
        )

        Assertions.assertThat<String?, Any?>(request.toMap())
            .extractingByKey("searchPreferences")
            .isEqualTo(java.util.Map.of<String, String>("searchProfile", "fixed_window", "searchEngineVersion", "v2"))
    }
}
