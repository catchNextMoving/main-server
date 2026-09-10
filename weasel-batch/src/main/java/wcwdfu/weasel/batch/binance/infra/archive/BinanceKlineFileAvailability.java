package wcwdfu.weasel.batch.binance.infra.archive;

public record BinanceKlineFileAvailability(
    boolean zipAvailable,
    boolean checksumAvailable
) {

    public boolean ready() {
        return zipAvailable && checksumAvailable;
    }
}
