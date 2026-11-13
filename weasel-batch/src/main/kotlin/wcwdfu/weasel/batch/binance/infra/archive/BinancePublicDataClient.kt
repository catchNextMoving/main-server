package wcwdfu.weasel.batch.binance.infra.archive

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.util.regex.Pattern

@Component
class BinancePublicDataClient(private val urlBuilder: BinancePublicDataUrlBuilder) {
    private val httpClient: HttpClient

    init {
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    }

    @kotlin.jvm.JvmOverloads
    fun listMonthlyKlineFiles(
        marketType: MarketType?,
        symbol: String,
        interval: String,
        startMonth: YearMonth? = null,
        endMonth: YearMonth? = null
    ): MutableList<BinanceKlineFile> {
        val normalizedSymbol: String = symbol.uppercase()
        if (startMonth != null && endMonth != null) {
            return listMonthlyKlineFilesInRange(marketType, normalizedSymbol, interval, startMonth, endMonth)
        }

        val directoryUrl = urlBuilder.buildKlineListingUrl(
            marketType!!,
            MarketDataPeriodType.MONTHLY,
            normalizedSymbol,
            interval
        )
        val body = fetchDirectory(directoryUrl)
        val months = extractMonthlyFileMonths(body, normalizedSymbol, interval)
        if (months.isEmpty()) {
            log.warn(
                "No Binance monthly kline files matched listing response. listingUrl={}, symbol={}, interval={}",
                directoryUrl,
                normalizedSymbol,
                interval
            )
        }

        return monthlyFiles(marketType, normalizedSymbol, interval, months)
    }

    fun listKlineFiles(
        marketType: MarketType?,
        symbol: String,
        interval: String,
        periodFilter: BinancePeriodFilter
    ): MutableList<BinanceKlineFile> {
        if (periodFilter.periodType == MarketDataPeriodType.DAILY) {
            return listDailyKlineFilesInRange(
                marketType,
                symbol.uppercase(),
                interval,
                requireNotNull(periodFilter.startDay),
                periodFilter.endDay
            )
        }
        return listMonthlyKlineFiles(
            marketType,
            symbol,
            interval,
            periodFilter.startMonth,
            periodFilter.endMonth
        )
    }

    private fun listMonthlyKlineFilesInRange(
        marketType: MarketType?,
        normalizedSymbol: String,
        interval: String,
        startMonth: YearMonth,
        endMonth: YearMonth?
    ): MutableList<BinanceKlineFile> {
        val months: MutableSet<YearMonth> = LinkedHashSet<YearMonth>()
        var current = startMonth
        while (!current.isAfter(endMonth)) {
            val listingUrl = urlBuilder.buildMonthlyKlineFileListingUrl(
                marketType!!,
                normalizedSymbol,
                interval,
                current
            )
            val body = fetchDirectory(listingUrl)
            val matchedMonths = extractMonthlyFileMonths(body, normalizedSymbol, interval)
            if (matchedMonths.isEmpty()) {
                log.warn(
                    "No Binance monthly kline file matched listing response. listingUrl={}, symbol={}, interval={}, month={}",
                    listingUrl,
                    normalizedSymbol,
                    interval,
                    current
                )
            }
            months.addAll(matchedMonths)
            current = current.plusMonths(1)
        }

        return monthlyFiles(marketType, normalizedSymbol, interval, months)
    }

    private fun listDailyKlineFilesInRange(
        marketType: MarketType?,
        normalizedSymbol: String,
        interval: String,
        startDay: LocalDate,
        endDay: LocalDate?
    ): MutableList<BinanceKlineFile> {
        val days: MutableSet<LocalDate> = LinkedHashSet<LocalDate>()
        var current = startDay
        while (!current.isAfter(endDay)) {
            val listingUrl = urlBuilder.buildDailyKlineFileListingUrl(
                marketType!!,
                normalizedSymbol,
                interval,
                current
            )
            val body = fetchDirectory(listingUrl)
            val matchedDays = extractDailyFileDays(body, normalizedSymbol, interval)
            if (matchedDays.isEmpty()) {
                log.warn(
                    "No Binance daily kline file matched listing response. listingUrl={}, symbol={}, interval={}, day={}",
                    listingUrl,
                    normalizedSymbol,
                    interval,
                    current
                )
            }
            days.addAll(matchedDays)
            current = current.plusDays(1)
        }

        return klineFiles(marketType, normalizedSymbol, interval, MarketDataPeriodType.DAILY, days)
    }

    private fun extractMonthlyFileMonths(
        body: String?,
        normalizedSymbol: String,
        interval: String
    ): MutableSet<YearMonth> {
        val zipPattern = Pattern.compile(
            ("<Key>[^<]*" + Pattern.quote(normalizedSymbol) + "-" + Pattern.quote(interval)
                    + "-(\\d{4}-\\d{2})\\.zip</Key>")
        )

        val months: MutableSet<YearMonth> = LinkedHashSet<YearMonth>()
        val matcher = zipPattern.matcher(body)
        while (matcher.find()) months.add(YearMonth.parse(matcher.group(1)))
        return months
    }

    private fun extractDailyFileDays(
        body: String?,
        normalizedSymbol: String,
        interval: String
    ): MutableSet<LocalDate> {
        val zipPattern = Pattern.compile(
            ("<Key>[^<]*" + Pattern.quote(normalizedSymbol) + "-" + Pattern.quote(interval)
                    + "-(\\d{4}-\\d{2}-\\d{2})\\.zip</Key>")
        )

        val days: MutableSet<LocalDate> = LinkedHashSet<LocalDate>()
        val matcher = zipPattern.matcher(body)
        while (matcher.find()) days.add(LocalDate.parse(matcher.group(1)))
        return days
    }

    private fun monthlyFiles(
        marketType: MarketType?,
        normalizedSymbol: String?,
        interval: String?,
        months: MutableSet<YearMonth>
    ): MutableList<BinanceKlineFile> {
        return klineFiles(
            marketType,
            normalizedSymbol,
            interval,
            MarketDataPeriodType.MONTHLY,
            months.stream().map<LocalDate> { month: YearMonth -> month.atDay(1) }.toList()
        )
    }

    private fun klineFiles(
        marketType: MarketType?,
        normalizedSymbol: String?,
        interval: String?,
        periodType: MarketDataPeriodType?,
        periodStarts: Iterable<LocalDate?>
    ): MutableList<BinanceKlineFile> {
        val files: MutableList<BinanceKlineFile> = ArrayList<BinanceKlineFile>()
        for (periodStart in periodStarts) {
            files.add(
                BinanceKlineFile(
                    periodStart,
                    urlBuilder.buildKlineZipUrl(
                        BinanceKlineIngestionRequest(
                            marketType,
                            normalizedSymbol,
                            interval,
                            periodType,
                            periodStart!!
                        )
                    )
                )
            )
        }
        return files
    }

    private fun fetchDirectory(directoryUrl: String?): String {
        try {
            val request = HttpRequest.newBuilder(URI.create(directoryUrl))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build()
            val response = httpClient.send<String?>(request, HttpResponse.BodyHandlers.ofString())
            log.debug(
                "Fetched Binance data listing. url={}, status={}, bodyLength={}",
                directoryUrl,
                response.statusCode(),
                response.body().length
            )
            if (response.statusCode() == 404) return ""
            check(!(response.statusCode() < 200 || response.statusCode() >= 300)) {
                ("Failed to list Binance data directory. status="
                        + response.statusCode() + ", url=" + directoryUrl)
            }
            return response.body()
        } catch (e: IOException) {
            throw IllegalStateException("Failed to list Binance data directory. url=" + directoryUrl, e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while listing Binance data directory. url=" + directoryUrl, e)
        }
    }

    fun checkDailyKlineFile(
        marketType: MarketType?,
        symbol: String,
        interval: String?,
        day: LocalDate?
    ): BinanceKlineFileAvailability {
        val normalizedSymbol: String = symbol.uppercase()
        val listingUrl = urlBuilder.buildDailyKlineFileListingUrl(
            marketType!!,
            normalizedSymbol,
            interval,
            day
        )
        val body = fetchDirectory(listingUrl)
        val fileName: String? = "%s-%s-%s.zip".format(normalizedSymbol, interval, day)
        return parseAvailability(body, fileName)
    }

    fun parseAvailability(listingBody: String, fileName: String?): BinanceKlineFileAvailability {
        val zipAvailable: Boolean = listingBody.contains(fileName + "</Key>")
        val checksumAvailable: Boolean = listingBody.contains(fileName + ".CHECKSUM</Key>")
        return BinanceKlineFileAvailability(zipAvailable, checksumAvailable)
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(BinancePublicDataClient::class.java) }
}
