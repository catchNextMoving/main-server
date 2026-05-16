package wcwdfu.weasel.batch.binance.service;

import java.time.LocalDate;
import org.springframework.core.env.Environment;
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
            getEnum(environment, "binance.ingestion.market-type", MarketType.class),
            getRequired(environment, "binance.ingestion.symbol").toUpperCase(),
            getRequired(environment, "binance.ingestion.interval"),
            getEnum(environment, "binance.ingestion.period-type", MarketDataPeriodType.class),
            LocalDate.parse(getRequired(environment, "binance.ingestion.period-start"))
        );
    }

    private static String getRequired(Environment environment, String key) {
        String value = environment.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required property: " + key);
        }
        return value.trim();
    }

    private static <T extends Enum<T>> T getEnum(Environment environment, String key, Class<T> enumType) {
        return Enum.valueOf(enumType, getRequired(environment, key).toUpperCase().replace('-', '_'));
    }
}
