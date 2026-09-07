package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.user.account.domain.AccountTier;

public record SearchEngineResultsRequest(
    @JsonProperty("request_id")
    String requestId,
    @JsonProperty("account_tier")
    AccountTier accountTier,
    @JsonProperty("input_pattern")
    ChartSearchInputPattern inputPattern,
    @JsonProperty("search_context")
    Map<String, Object> searchContext,
    @JsonProperty("search_options")
    ChartSearchEffectiveOptions searchOptions
) {

    public static SearchEngineResultsRequest from(ChartSearchRequest request) {
        return new SearchEngineResultsRequest(
            request.getId() == null ? null : String.valueOf(request.getId()),
            request.getAccountTier(),
            request.getInputPatternJson(),
            request.getSearchContextJson(),
            request.getEffectiveSearchOptionsJson() == null
                ? SearchEngineSearchRequest.from(request).searchOptions()
                : request.getEffectiveSearchOptionsJson()
        );
    }
}
