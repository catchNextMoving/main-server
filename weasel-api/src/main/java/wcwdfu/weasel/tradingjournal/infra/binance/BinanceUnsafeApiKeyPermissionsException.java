package wcwdfu.weasel.tradingjournal.infra.binance;

import java.util.List;

public class BinanceUnsafeApiKeyPermissionsException extends BinanceJournalClientException {

    private final List<String> enabledPermissions;

    public BinanceUnsafeApiKeyPermissionsException(List<String> enabledPermissions) {
        super("BINANCE_API_KEY_UNSAFE_PERMISSIONS");
        this.enabledPermissions = List.copyOf(enabledPermissions);
    }

    public List<String> getEnabledPermissions() {
        return enabledPermissions;
    }
}
