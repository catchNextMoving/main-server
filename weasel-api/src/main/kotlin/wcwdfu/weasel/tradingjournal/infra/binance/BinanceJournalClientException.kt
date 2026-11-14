package wcwdfu.weasel.tradingjournal.infra.binance

open class BinanceJournalClientException : RuntimeException {
    val code: String?

    constructor(code: String?) : super(code) { this.code = code }

    constructor(code: String?, cause: Throwable?) : super(code, cause) { this.code = code }
}
