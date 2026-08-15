package wcwdfu.weasel.batch.binance.infra;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.Duration;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFile;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFileAvailability;
import wcwdfu.weasel.batch.binance.dto.BinancePeriodFilter;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinancePublicDataClient {

    private static final Logger log = LoggerFactory.getLogger(BinancePublicDataClient.class);

    private final BinancePublicDataUrlBuilder urlBuilder;
    private final HttpClient httpClient;

    public BinancePublicDataClient(BinancePublicDataUrlBuilder urlBuilder) {
        this.urlBuilder = urlBuilder;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    public List<BinanceKlineFile> listMonthlyKlineFiles(
        MarketType marketType,
        String symbol,
        String interval
    ) {
        return listMonthlyKlineFiles(marketType, symbol, interval, null, null);
    }

    public List<BinanceKlineFile> listMonthlyKlineFiles(
        MarketType marketType,
        String symbol,
        String interval,
        YearMonth startMonth,
        YearMonth endMonth
    ) {
        String normalizedSymbol = symbol.toUpperCase(Locale.ROOT);
        if (startMonth != null && endMonth != null) {
            return listMonthlyKlineFilesInRange(marketType, normalizedSymbol, interval, startMonth, endMonth);
        }

        String directoryUrl = urlBuilder.buildKlineListingUrl(
            marketType,
            MarketDataPeriodType.MONTHLY,
            normalizedSymbol,
            interval
        );
        String body = fetchDirectory(directoryUrl);
        Set<YearMonth> months = extractMonthlyFileMonths(body, normalizedSymbol, interval);
        if (months.isEmpty()) {
            log.warn(
                "No Binance monthly kline files matched listing response. listingUrl={}, symbol={}, interval={}",
                directoryUrl,
                normalizedSymbol,
                interval
            );
        }

        return monthlyFiles(marketType, normalizedSymbol, interval, months);
    }

    public List<BinanceKlineFile> listKlineFiles(
        MarketType marketType,
        String symbol,
        String interval,
        BinancePeriodFilter periodFilter
    ) {
        if (periodFilter.periodType() == MarketDataPeriodType.DAILY) {
            return listDailyKlineFilesInRange(
                marketType,
                symbol.toUpperCase(Locale.ROOT),
                interval,
                periodFilter.startDay(),
                periodFilter.endDay()
            );
        }
        return listMonthlyKlineFiles(
            marketType,
            symbol,
            interval,
            periodFilter.startMonth(),
            periodFilter.endMonth()
        );
    }

    private List<BinanceKlineFile> listMonthlyKlineFilesInRange(
        MarketType marketType,
        String normalizedSymbol,
        String interval,
        YearMonth startMonth,
        YearMonth endMonth
    ) {
        Set<YearMonth> months = new LinkedHashSet<>();
        YearMonth current = startMonth;
        while (!current.isAfter(endMonth)) {
            String listingUrl = urlBuilder.buildMonthlyKlineFileListingUrl(
                marketType,
                normalizedSymbol,
                interval,
                current
            );
            String body = fetchDirectory(listingUrl);
            Set<YearMonth> matchedMonths = extractMonthlyFileMonths(body, normalizedSymbol, interval);
            if (matchedMonths.isEmpty()) {
                log.warn(
                    "No Binance monthly kline file matched listing response. listingUrl={}, symbol={}, interval={}, month={}",
                    listingUrl,
                    normalizedSymbol,
                    interval,
                    current
                );
            }
            months.addAll(matchedMonths);
            current = current.plusMonths(1);
        }

        return monthlyFiles(marketType, normalizedSymbol, interval, months);
    }

    private List<BinanceKlineFile> listDailyKlineFilesInRange(
        MarketType marketType,
        String normalizedSymbol,
        String interval,
        LocalDate startDay,
        LocalDate endDay
    ) {
        Set<LocalDate> days = new LinkedHashSet<>();
        LocalDate current = startDay;
        while (!current.isAfter(endDay)) {
            String listingUrl = urlBuilder.buildDailyKlineFileListingUrl(
                marketType,
                normalizedSymbol,
                interval,
                current
            );
            String body = fetchDirectory(listingUrl);
            Set<LocalDate> matchedDays = extractDailyFileDays(body, normalizedSymbol, interval);
            if (matchedDays.isEmpty()) {
                log.warn(
                    "No Binance daily kline file matched listing response. listingUrl={}, symbol={}, interval={}, day={}",
                    listingUrl,
                    normalizedSymbol,
                    interval,
                    current
                );
            }
            days.addAll(matchedDays);
            current = current.plusDays(1);
        }

        return klineFiles(marketType, normalizedSymbol, interval, MarketDataPeriodType.DAILY, days);
    }

    private Set<YearMonth> extractMonthlyFileMonths(String body, String normalizedSymbol, String interval) {
        Pattern zipPattern = Pattern.compile(
            "<Key>[^<]*" + Pattern.quote(normalizedSymbol) + "-" + Pattern.quote(interval)
                + "-(\\d{4}-\\d{2})\\.zip</Key>"
        );

        Set<YearMonth> months = new LinkedHashSet<>();
        Matcher matcher = zipPattern.matcher(body);
        while (matcher.find()) {
            months.add(YearMonth.parse(matcher.group(1)));
        }
        return months;
    }

    private Set<LocalDate> extractDailyFileDays(String body, String normalizedSymbol, String interval) {
        Pattern zipPattern = Pattern.compile(
            "<Key>[^<]*" + Pattern.quote(normalizedSymbol) + "-" + Pattern.quote(interval)
                + "-(\\d{4}-\\d{2}-\\d{2})\\.zip</Key>"
        );

        Set<LocalDate> days = new LinkedHashSet<>();
        Matcher matcher = zipPattern.matcher(body);
        while (matcher.find()) {
            days.add(LocalDate.parse(matcher.group(1)));
        }
        return days;
    }

    private List<BinanceKlineFile> monthlyFiles(
        MarketType marketType,
        String normalizedSymbol,
        String interval,
        Set<YearMonth> months
    ) {
        return klineFiles(
            marketType,
            normalizedSymbol,
            interval,
            MarketDataPeriodType.MONTHLY,
            months.stream().map(month -> month.atDay(1)).toList()
        );
    }

    private List<BinanceKlineFile> klineFiles(
        MarketType marketType,
        String normalizedSymbol,
        String interval,
        MarketDataPeriodType periodType,
        Iterable<LocalDate> periodStarts
    ) {
        List<BinanceKlineFile> files = new ArrayList<>();
        for (LocalDate periodStart : periodStarts) {
            files.add(new BinanceKlineFile(
                periodStart,
                urlBuilder.buildKlineZipUrl(
                    new BinanceKlineIngestionRequest(
                        marketType,
                        normalizedSymbol,
                        interval,
                        periodType,
                        periodStart
                    )
                )
            ));
        }
        return files;
    }

    private String fetchDirectory(String directoryUrl) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(directoryUrl))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            log.debug(
                "Fetched Binance data listing. url={}, status={}, bodyLength={}",
                directoryUrl,
                response.statusCode(),
                response.body().length()
            );
            if (response.statusCode() == 404) {
                return "";
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Failed to list Binance data directory. status="
                    + response.statusCode() + ", url=" + directoryUrl);
            }
            return response.body();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to list Binance data directory. url=" + directoryUrl, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while listing Binance data directory. url=" + directoryUrl, e);
        }
    }

    public BinanceKlineFileAvailability checkDailyKlineFile(
        MarketType marketType,
        String symbol,
        String interval,
        LocalDate day
    ) {
        String normalizedSymbol = symbol.toUpperCase(Locale.ROOT);
        String listingUrl = urlBuilder.buildDailyKlineFileListingUrl(
            marketType,
            normalizedSymbol,
            interval,
            day
        );
        String body = fetchDirectory(listingUrl);
        String fileName = "%s-%s-%s.zip".formatted(normalizedSymbol, interval, day);
        return parseAvailability(body, fileName);
    }

    BinanceKlineFileAvailability parseAvailability(String listingBody, String fileName) {
        boolean zipAvailable = listingBody.contains(fileName + "</Key>");
        boolean checksumAvailable = listingBody.contains(fileName + ".CHECKSUM</Key>");
        return new BinanceKlineFileAvailability(zipAvailable, checksumAvailable);
    }
}
