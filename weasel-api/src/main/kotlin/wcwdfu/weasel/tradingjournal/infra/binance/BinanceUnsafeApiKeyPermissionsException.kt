package wcwdfu.weasel.tradingjournal.infra.binance

class BinanceUnsafeApiKeyPermissionsException(enabledPermissions: MutableList<String>) :
    BinanceJournalClientException("BINANCE_API_KEY_UNSAFE_PERMISSIONS") {
    val enabledPermissions: MutableList<String>?

    init { this.enabledPermissions = java.util.List.copyOf<String>(enabledPermissions) }
}
