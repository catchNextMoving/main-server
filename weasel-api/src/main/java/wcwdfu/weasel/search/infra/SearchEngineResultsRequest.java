package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchRequest;

public record SearchEngineResultsRequest(
    @JsonProperty("request_id")
    String requestId,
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
            request.getInputPatternJson(),
            request.getSearchContextJson(),
            request.getEffectiveSearchOptionsJson() == null
                ? SearchEngineSearchRequest.from(request).searchOptions()
                : request.getEffectiveSearchOptionsJson()
        );
    }
}
