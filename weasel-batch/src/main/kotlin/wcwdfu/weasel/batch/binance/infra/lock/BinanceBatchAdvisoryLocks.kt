package wcwdfu.weasel.batch.binance.infra.lock

object BinanceBatchAdvisoryLocks {
    const val DAILY_COORDINATOR: String = "weasel:binance:daily-market-data-coordinator"
    const val SYMBOL_CATALOG: String = "weasel:binance:symbol-catalog-sync"
    const val HISTORICAL_MONTH_RECOVERY: String = "weasel:binance:historical-month-recovery"
}
