package wcwdfu.weasel.batch.binance.infra.lock;



public final class BinanceBatchAdvisoryLocks {

    public static final String DAILY_COORDINATOR = "weasel:binance:daily-market-data-coordinator";
    public static final String SYMBOL_CATALOG = "weasel:binance:symbol-catalog-sync";
    public static final String HISTORICAL_MONTH_RECOVERY = "weasel:binance:historical-month-recovery";

    private BinanceBatchAdvisoryLocks() {
    }
}
