package wcwdfu.weasel.search.infra

import com.fasterxml.jackson.annotation.JsonProperty
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.user.account.domain.AccountTier

@kotlin.jvm.JvmRecord
data class SearchEngineResultsRequest(
    @get:JsonProperty("request_id") @param:JsonProperty("request_id") val requestId: String?,
    @get:JsonProperty("account_tier") @param:JsonProperty("account_tier") val accountTier: AccountTier?,
    @get:JsonProperty("search_pipeline_version") @param:JsonProperty("search_pipeline_version") val searchPipelineVersion: String?,
    @get:JsonProperty("input_pattern") @param:JsonProperty("input_pattern") val inputPattern: ChartSearchInputPattern?,
    @get:JsonProperty("search_context") @param:JsonProperty("search_context") val searchContext: MutableMap<String, Any?>?,
    @get:JsonProperty("search_options") @param:JsonProperty("search_options") val searchOptions: ChartSearchEffectiveOptions?
) {
    constructor(
        requestId: String?,
        accountTier: AccountTier?,
        inputPattern: ChartSearchInputPattern?,
        searchContext: MutableMap<String, Any?>?,
        searchOptions: ChartSearchEffectiveOptions?
    ) : this(
        requestId,
        accountTier,
        "v1",
        inputPattern,
        searchContext,
        searchOptions
    )

    companion object {
        fun from(request: ChartSearchRequest): SearchEngineResultsRequest {
            return SearchEngineResultsRequest(
                if (request.id == null) null else request.id.toString(),
                request.accountTier,
                request.searchEngineId,
                request.inputPatternJson,
                request.searchContextJson,
                if (request.effectiveSearchOptionsJson == null)
                    SearchEngineSearchRequest.Companion.from(request).searchOptions
                else
                    request.effectiveSearchOptionsJson
            )
        }
    }
}
