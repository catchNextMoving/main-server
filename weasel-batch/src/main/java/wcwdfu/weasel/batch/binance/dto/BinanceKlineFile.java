package wcwdfu.weasel.batch.binance.dto;

import java.time.LocalDate;

public record BinanceKlineFile(
    LocalDate periodStart,
    String sourceUrl
) {
}
