package wcwdfu.weasel.batch.binance.infra;

import java.time.format.DateTimeFormatter;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.service.BinanceKlineIngestionRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinancePublicDataUrlBuilder {

    private static final String BASE_URL = "https://data.binance.vision/data";
    private static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM");

    public String buildKlineZipUrl(BinanceKlineIngestionRequest request) {
        String periodPath = request.periodType().name().toLowerCase();
        String tradingTypePath = tradingTypePath(request.marketType());
        String periodToken = periodToken(request);

        return "%s/%s/%s/klines/%s/%s/%s-%s-%s.zip".formatted(
            BASE_URL,
            tradingTypePath,
            periodPath,
            request.symbol(),
            request.interval(),
            request.symbol(),
            request.interval(),
            periodToken
        );
    }

    private String tradingTypePath(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot";
            case USD_M_FUTURES -> "futures/um";
            case COIN_M_FUTURES -> "futures/cm";
        };
    }

    private String periodToken(BinanceKlineIngestionRequest request) {
        if (request.periodType() == MarketDataPeriodType.MONTHLY) {
            return request.periodStart().format(MONTH_FORMATTER);
        }
        return request.periodStart().toString();
    }
}
