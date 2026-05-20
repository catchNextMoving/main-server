package wcwdfu.weasel.batch.binance.infra;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyKlineFile;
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
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    public List<BinanceMonthlyKlineFile> listMonthlyKlineFiles(
        MarketType marketType,
        String symbol,
        String interval
    ) {
        String normalizedSymbol = symbol.toUpperCase();
        String directoryUrl = urlBuilder.buildKlineListingUrl(
            marketType,
            MarketDataPeriodType.MONTHLY,
            normalizedSymbol,
            interval
        );
        String body = fetchDirectory(directoryUrl);
        Pattern zipPattern = Pattern.compile(
            "<Key>[^<]*" + Pattern.quote(normalizedSymbol) + "-" + Pattern.quote(interval)
                + "-(\\d{4}-\\d{2})\\.zip</Key>"
        );

        Set<YearMonth> months = new LinkedHashSet<>();
        Matcher matcher = zipPattern.matcher(body);
        while (matcher.find()) {
            months.add(YearMonth.parse(matcher.group(1)));
        }
        if (months.isEmpty()) {
            log.warn(
                "No Binance monthly kline files matched listing response. listingUrl={}, symbol={}, interval={}",
                directoryUrl,
                normalizedSymbol,
                interval
            );
        }

        List<BinanceMonthlyKlineFile> files = new ArrayList<>();
        for (YearMonth month : months) {
            LocalDate periodStart = month.atDay(1);
            files.add(new BinanceMonthlyKlineFile(
                periodStart,
                urlBuilder.buildKlineZipUrl(
                    new BinanceKlineIngestionRequest(
                        marketType,
                        normalizedSymbol,
                        interval,
                        MarketDataPeriodType.MONTHLY,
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
                .GET()
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            log.info(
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
}
