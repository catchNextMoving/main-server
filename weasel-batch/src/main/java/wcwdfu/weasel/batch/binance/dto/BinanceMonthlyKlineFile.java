package wcwdfu.weasel.batch.binance.dto;

import java.time.LocalDate;

public record BinanceMonthlyKlineFile(
    LocalDate periodStart,
    String sourceUrl
) {
}
