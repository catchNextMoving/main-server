package wcwdfu.weasel.tradingjournal.infra.binance;

public class BinanceJournalClientException extends RuntimeException {

    private final String code;

    public BinanceJournalClientException(String code) {
        super(code);
        this.code = code;
    }

    public BinanceJournalClientException(String code, Throwable cause) {
        super(code, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
