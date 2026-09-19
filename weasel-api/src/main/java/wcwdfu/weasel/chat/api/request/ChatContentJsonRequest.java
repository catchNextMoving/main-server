package wcwdfu.weasel.chat.api.request;

import java.util.LinkedHashMap;
import java.util.Map;

public record ChatContentJsonRequest(
    Integer resultLimit,
    Integer resultOffset,
    SearchPreferences searchPreferences
) {

    public Map<String, Object> toMap() {
        Map<String, Object> json = new LinkedHashMap<>();
        if (resultLimit != null) {
            json.put("resultLimit", resultLimit);
        }
        if (resultOffset != null) {
            json.put("resultOffset", resultOffset);
        }
        if (searchPreferences != null) {
            json.put("searchPreferences", searchPreferences.toMap());
        }
        return json;
    }

    public record SearchPreferences(
        String searchProfile,
        String timeframeMode,
        String symbolMode,
        String assetScope,
        String instrumentTypeScope,
        String productFormScope,
        String searchEngineVersion
    ) {

        public SearchPreferences(
            String searchProfile,
            String timeframeMode,
            String symbolMode,
            String assetScope,
            String instrumentTypeScope,
            String productFormScope
        ) {
            this(
                searchProfile,
                timeframeMode,
                symbolMode,
                assetScope,
                instrumentTypeScope,
                productFormScope,
                null
            );
        }

        public SearchPreferences(
            String searchProfile,
            String timeframeMode,
            String symbolMode,
            String assetScope,
            String instrumentTypeScope
        ) {
            this(searchProfile, timeframeMode, symbolMode, assetScope, instrumentTypeScope, null, null);
        }

        private Map<String, Object> toMap() {
            Map<String, Object> json = new LinkedHashMap<>();
            if (searchProfile != null) {
                json.put("searchProfile", searchProfile);
            }
            if (timeframeMode != null) {
                json.put("timeframeMode", timeframeMode);
            }
            if (symbolMode != null) {
                json.put("symbolMode", symbolMode);
            }
            if (assetScope != null) {
                json.put("assetScope", assetScope);
            }
            if (instrumentTypeScope != null) {
                json.put("instrumentTypeScope", instrumentTypeScope);
            }
            if (productFormScope != null) {
                json.put("productFormScope", productFormScope);
            }
            if (searchEngineVersion != null) {
                json.put("searchEngineVersion", searchEngineVersion);
            }
            return json;
        }
    }
}
