package wcwdfu.weasel.search.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.search.infra.SearchEngineSearchResponse

object ChartSearchProgressiveContract {
    fun requirePayload(response: SearchEngineSearchResponse, field: String?, payload: Any?) {
        check(!(payload == null || payload is MutableMap<*, *> && payload.isEmpty())) {
            "Search engine response for request %s is missing %s.".format(
                response.requestId,
                field
            )
        }
    }

    fun validateEffectiveOptions(response: SearchEngineSearchResponse) {
        val options = response.effectiveSearchOptions
        var hash = response.effectiveSearchOptionsHash
        hash = if (hash == null || hash.isJavaBlank()) null else hash
        if (options == null && hash == null) return
        check(!(options == null || hash == null)) { "Search engine effective options and hash must be returned together." }
        check(!(response.searchContext == null || hash != response.searchContext.get("effectiveSearchOptionsHash"))) { "Search engine effective options hash does not match search context." }
    }
}
