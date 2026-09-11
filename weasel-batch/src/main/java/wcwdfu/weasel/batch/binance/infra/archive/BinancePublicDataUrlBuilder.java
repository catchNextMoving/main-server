package wcwdfu.weasel.batch.binance.infra.archive;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinancePublicDataUrlBuilder {

    private static final String HOST_URL = "https://data.binance.vision";
    private static final String DATA_BASE_URL = HOST_URL + "/data";
    private static final String S3_LISTING_URL = "https://s3-ap-northeast-1.amazonaws.com/data.binance.vision";
    private static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM");

    public String buildKlineZipUrl(BinanceKlineIngestionRequest request) {
        String periodToken = periodToken(request);

        return "%s/%s-%s-%s.zip".formatted(
            buildKlineDirectoryUrl(
                request.marketType(),
                request.periodType(),
                request.symbol(),
                request.interval()
            ),
            request.symbol(),
            request.interval(),
            periodToken
        );
    }

    public String buildKlineDirectoryUrl(
        MarketType marketType,
        MarketDataPeriodType periodType,
        String symbol,
        String interval
    ) {
        String periodPath = periodType.name().toLowerCase(Locale.ROOT);
        String tradingTypePath = tradingTypePath(marketType);

        return "%s/%s/%s/klines/%s/%s".formatted(
            DATA_BASE_URL,
            tradingTypePath,
            periodPath,
            symbol,
            interval
        );
    }

    public String buildKlineListingUrl(
        MarketType marketType,
        MarketDataPeriodType periodType,
        String symbol,
        String interval
    ) {
        String prefix = "data/%s/%s/klines/%s/%s/".formatted(
            tradingTypePath(marketType),
            periodType.name().toLowerCase(Locale.ROOT),
            symbol,
            interval
        );
        return "%s?prefix=%s".formatted(S3_LISTING_URL, prefix);
    }

    public String buildMonthlyKlineFileListingUrl(
        MarketType marketType,
        String symbol,
        String interval,
        YearMonth month
    ) {
        String prefix = "data/%s/%s/klines/%s/%s/%s-%s-%s.zip".formatted(
            tradingTypePath(marketType),
            MarketDataPeriodType.MONTHLY.name().toLowerCase(Locale.ROOT),
            symbol,
            interval,
            symbol,
            interval,
            month.format(MONTH_FORMATTER)
        );
        return "%s?prefix=%s".formatted(S3_LISTING_URL, prefix);
    }

    public String buildDailyKlineFileListingUrl(
        MarketType marketType,
        String symbol,
        String interval,
        LocalDate day
    ) {
        String prefix = "data/%s/%s/klines/%s/%s/%s-%s-%s.zip".formatted(
            tradingTypePath(marketType),
            MarketDataPeriodType.DAILY.name().toLowerCase(Locale.ROOT),
            symbol,
            interval,
            symbol,
            interval,
            day
        );
        return "%s?prefix=%s".formatted(S3_LISTING_URL, prefix);
    }

    public String buildDailyKlineZipUrl(
        MarketType marketType,
        String symbol,
        String interval,
        LocalDate day
    ) {
        return buildKlineZipUrl(new BinanceKlineIngestionRequest(
            marketType,
            symbol,
            interval,
            MarketDataPeriodType.DAILY,
            day
        ));
    }

    public String buildMonthlyKlineZipUrl(
        MarketType marketType,
        String symbol,
        String interval,
        YearMonth month
    ) {
        return buildKlineZipUrl(new BinanceKlineIngestionRequest(
            marketType,
            symbol,
            interval,
            MarketDataPeriodType.MONTHLY,
            month.atDay(1)
        ));
    }

    public String buildMonthlyKlineSymbolListingUrl(MarketType marketType, String marker) {
        String url = "%s?delimiter=%%2F&prefix=%s".formatted(
            S3_LISTING_URL,
            encodeQueryParameter(monthlyKlineSymbolPrefix(marketType))
        );
        if (marker == null || marker.isBlank()) return url;
        return url + "&marker=" + encodeQueryParameter(marker);
    }

    public String monthlyKlineSymbolPrefix(MarketType marketType) {
        return "data/%s/monthly/klines/".formatted(tradingTypePath(marketType));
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

    private String encodeQueryParameter(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
