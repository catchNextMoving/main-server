package wcwdfu.weasel.tradingjournal.api;

public final class TradingJournalRequests {

    private TradingJournalRequests() {
    }

    public record Connect(String apiKey, String apiSecret) {
    }

    public record UpdateMemo(String memo) {
    }

    public record UpdateEpisodeState(Boolean important, Boolean hidden) {
    }
}
