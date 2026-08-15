package wcwdfu.weasel.batch.binance.dto;

public record BinanceKlineFileAvailability(
    boolean zipAvailable,
    boolean checksumAvailable
) {

    public boolean ready() {
        return zipAvailable && checksumAvailable;
    }
}
