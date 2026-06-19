package wcwdfu.weasel.search.infra;

import wcwdfu.weasel.search.domain.ChartSearchRequest;

public record SearchEngineSearchRequest(
    Long requestId,
    Long userId,
    Long threadId,
    Long userMessageId,
    Long imageAttachmentId,
    String searchMode,
    String prompt,
    int resultLimit,
    int resultOffset,
    SearchPreferences searchPreferences
) {

    static SearchEngineSearchRequest from(ChartSearchRequest request) {
        return new SearchEngineSearchRequest(
            request.getId(),
            request.getUserAccount().getId(),
            request.getThread().getId(),
            request.getUserMessage().getId(),
            request.getImageAttachment().getId(),
            request.getSearchMode().name(),
            request.getPromptText(),
            request.getResultLimit(),
            request.getResultOffset(),
            new SearchPreferences(
                searchProfile(request),
                request.getTimeframeMode().name(),
                request.getSymbolMode().name(),
                request.getAssetScope().name(),
                request.getInstrumentTypeScope().name(),
                request.getMarketScope() == null ? null : request.getMarketScope().name(),
                request.getTimeframe() == null ? null : request.getTimeframe().getCode(),
                request.getSymbolText()
            )
        );
    }

    private static String searchProfile(ChartSearchRequest request) {
        Object value = request.getSearchSettingsJson() == null
            ? null
            : request.getSearchSettingsJson().get("searchProfile");
        if (value instanceof String searchProfile && !searchProfile.isBlank()) {
            return searchProfile;
        }
        return "fixed_window";
    }

    public record SearchPreferences(
        String searchProfile,
        String timeframeMode,
        String symbolMode,
        String assetScope,
        String instrumentTypeScope,
        String marketScope,
        String timeframe,
        String symbol
    ) {
    }
}
