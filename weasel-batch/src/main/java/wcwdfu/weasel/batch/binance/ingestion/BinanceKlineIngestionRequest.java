package wcwdfu.weasel.batch.binance.ingestion;

import java.time.LocalDate;
import java.util.Locale;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinanceKlineIngestionRequest(
    MarketType marketType,
    String symbol,
    String interval,
    MarketDataPeriodType periodType,
    LocalDate periodStart
) {

    public static BinanceKlineIngestionRequest from(Environment environment) {
        return new BinanceKlineIngestionRequest(
            BinanceJobProperties.getEnum(environment, "market-type", MarketType.class),
            BinanceJobProperties.getRequired(environment, "symbol").toUpperCase(Locale.ROOT),
            BinanceJobProperties.getRequired(environment, "interval"),
            BinanceJobProperties.getEnum(environment, "period-type", MarketDataPeriodType.class),
            LocalDate.parse(BinanceJobProperties.getRequired(environment, "period-start"))
        );
    }

    public static BinanceKlineIngestionRequest from(MarketDataFile dataFile) {
        return new BinanceKlineIngestionRequest(
            dataFile.getMarketSymbol().getMarketType(),
            dataFile.getMarketSymbol().getSymbol(),
            dataFile.getInterval(),
            dataFile.getPeriodType(),
            dataFile.getPeriodStart()
        );
    }
}
