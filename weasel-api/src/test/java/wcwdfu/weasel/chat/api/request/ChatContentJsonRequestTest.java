package wcwdfu.weasel.chat.api.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ChatContentJsonRequestTest {

    @Test
    void toMapShouldKeepSearchProfilePreference() {
        ChatContentJsonRequest request = new ChatContentJsonRequest(
            20,
            0,
            new ChatContentJsonRequest.SearchPreferences(
                "fixed_window",
                null,
                null,
                null,
                null
            )
        );

        assertThat(request.toMap()).containsEntry("resultLimit", 20);
        assertThat(request.toMap()).containsEntry("resultOffset", 0);
        assertThat(request.toMap())
            .extractingByKey("searchPreferences")
            .isEqualTo(Map.of("searchProfile", "fixed_window"));
    }

    @Test
    void toMapShouldKeepProductFormScopeIndependentFromInstrumentTypeScope() {
        ChatContentJsonRequest request = new ChatContentJsonRequest(
            20,
            0,
            new ChatContentJsonRequest.SearchPreferences(
                "fixed_window",
                "ANY_TIMEFRAME",
                "ANY_SYMBOL",
                "ANY_ASSET_CLASS",
                "ANY",
                "SAME_PRODUCT_FORM"
            )
        );

        assertThat(request.toMap())
            .extractingByKey("searchPreferences")
            .isEqualTo(Map.of(
                "searchProfile", "fixed_window",
                "timeframeMode", "ANY_TIMEFRAME",
                "symbolMode", "ANY_SYMBOL",
                "assetScope", "ANY_ASSET_CLASS",
                "instrumentTypeScope", "ANY",
                "productFormScope", "SAME_PRODUCT_FORM"
            ));
    }

    @Test
    void toMapShouldKeepExplicitSearchEngineVersion() {
        ChatContentJsonRequest request = new ChatContentJsonRequest(
            20,
            0,
            new ChatContentJsonRequest.SearchPreferences(
                "fixed_window",
                null,
                null,
                null,
                null,
                null,
                "v2"
            )
        );

        assertThat(request.toMap())
            .extractingByKey("searchPreferences")
            .isEqualTo(Map.of("searchProfile", "fixed_window", "searchEngineVersion", "v2"));
    }
}
