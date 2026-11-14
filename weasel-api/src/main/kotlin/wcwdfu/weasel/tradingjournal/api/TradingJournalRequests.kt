package wcwdfu.weasel.tradingjournal.api

class TradingJournalRequests private constructor() {
    @kotlin.jvm.JvmRecord
    data class Connect(val apiKey: String?, val apiSecret: String?)

    @kotlin.jvm.JvmRecord
    data class UpdateMemo(val memo: String?)

    @kotlin.jvm.JvmRecord
    data class UpdateEpisodeState(val important: Boolean?, val hidden: Boolean?)
}
