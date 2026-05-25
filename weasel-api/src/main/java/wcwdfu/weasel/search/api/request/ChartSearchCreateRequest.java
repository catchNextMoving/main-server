public record ChartSearchCreateRequest(
    Integer resultLimit,
    SearchPreferences searchPreferences
) {

    public record SearchPreferences(
        String timeframeMode,
        String symbolMode,
        String assetScope,
        String instrumentTypeScope
    ) {
    }
}
