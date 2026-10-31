package wcwdfu.weasel.search.service;

import java.util.Map;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

final class ChartSearchProgressiveContract {
    private ChartSearchProgressiveContract() { }

    static void requirePayload(SearchEngineSearchResponse response, String field, Object payload) {
        if (payload == null || payload instanceof Map<?, ?> map && map.isEmpty()) {
            throw new IllegalStateException("Search engine response for request %s is missing %s.".formatted(response.requestId(), field));
        }
    }

    static void validateEffectiveOptions(SearchEngineSearchResponse response) {
        var options = response.effectiveSearchOptions();
        String hash = response.effectiveSearchOptionsHash();
        hash = hash == null || hash.isBlank() ? null : hash;
        if (options == null && hash == null) return;
        if (options == null || hash == null) {
            throw new IllegalStateException("Search engine effective options and hash must be returned together.");
        }
        if (response.searchContext() == null || !hash.equals(response.searchContext().get("effectiveSearchOptionsHash"))) {
            throw new IllegalStateException("Search engine effective options hash does not match search context.");
        }
    }
}
