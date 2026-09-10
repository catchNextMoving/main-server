package wcwdfu.weasel.batch.binance.infra.archive;

import java.time.LocalDate;

public record BinanceKlineFile(
    LocalDate periodStart,
    String sourceUrl
) {
}
