package wcwdfu.weasel.batch.binance.importing.discovery

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataClient
import wcwdfu.weasel.batch.binance.infra.exchange.BinanceExchangeInfoClient
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType

@Service
class BinanceMonthlyDiscoveryService(
    private val exchangeInfoClient: BinanceExchangeInfoClient,
    private val publicDataClient: BinancePublicDataClient,
    private val marketSymbolResolver: BinanceMarketSymbolResolver,
    private val intervalRepository: KlineIntervalRepository,
    private val dataFileRepository: MarketDataFileRepository
) {

    fun discover(request: BinanceMonthlyDiscoveryRequest): BinanceMonthlyDiscoveryResult {
        var scannedFileCount = 0
        var createdFileCount = 0
        var existingFileCount = 0

        val intervals = resolveIntervals(request)

        for (marketType in request.marketTypes!!) {
            val symbols = resolveSymbols(request, marketType)
            log.info(
                "Resolved Binance kline discovery targets. marketType={}, symbolCount={}, intervalCount={}, quoteAssets={}, periodType={}, startMonth={}, endMonth={}, startDay={}, endDay={}",
                marketType,
                symbols.size,
                intervals.size,
                request.quoteAssets,
                request.periodType(),
                request.startMonth(),
                request.endMonth(),
                request.startDay(),
                request.endDay()
            )

            for (symbol in symbols) {
                val marketSymbol = marketSymbolResolver.findOrCreate(symbol)
                for (interval in intervals) {
                    val files = publicDataClient.listKlineFiles(
                        marketType,
                        marketSymbol.symbol!!,
                        interval,
                        request.periodFilter!!
                    )
                    log.info(
                        "Discovered Binance kline listing. marketType={}, symbol={}, interval={}, periodType={}, fileCount={}",
                        marketType,
                        marketSymbol.symbol,
                        interval,
                        request.periodType(),
                        files.size
                    )

                    for (file in files) {
                        scannedFileCount++
                        val exists = dataFileRepository
                            .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                                marketSymbol.id,
                                MarketDataType.KLINES,
                                interval,
                                request.periodType(),
                                file.periodStart
                            )
                            .isPresent()

                        if (exists) {
                            existingFileCount++
                            continue
                        }

                        dataFileRepository.save<MarketDataFile>(
                            MarketDataFile(
                                marketSymbol,
                                MarketDataType.KLINES,
                                interval,
                                request.periodType(),
                                file.periodStart,
                                file.sourceUrl
                            )
                        )
                        createdFileCount++
                    }
                }
            }
        }

        log.info(
            "Completed Binance monthly discovery. scannedFileCount={}, createdFileCount={}, existingFileCount={}",
            scannedFileCount,
            createdFileCount,
            existingFileCount
        )
        return BinanceMonthlyDiscoveryResult(scannedFileCount, createdFileCount, existingFileCount)
    }

    private fun resolveSymbols(
        request: BinanceMonthlyDiscoveryRequest,
        marketType: MarketType?
    ): MutableList<BinanceSymbolInfo> {
        if (request.symbols!!.size == 1 && BinanceJobProperties.ALL_SYMBOLS == request.symbols.get(0)) {
            val symbols = exchangeInfoClient.listTradingSymbols(marketType!!, request.quoteAssets!!)
            if (request.maxSymbols == null) return symbols
            return symbols.stream()
                .limit(request.maxSymbols.toLong())
                .toList()
        }
        return request.symbols.stream()
            .map<BinanceSymbolInfo> { symbol: String ->
                BinanceSymbolInfo(
                    marketType,
                    symbol,
                    null,
                    null,
                    MarketSymbolStatus.UNKNOWN,
                    null,
                    null,
                    null
                )
            }
            .toList()
    }

    private fun resolveIntervals(request: BinanceMonthlyDiscoveryRequest): MutableList<String> {
        if (request.intervals!!.size == 1
            && BinanceJobProperties.TARGET_INTERVALS_TOKEN.equals(request.intervals.get(0), ignoreCase = true)
        ) { return BinanceJobProperties.TARGET_INTERVALS }

        val intervals: MutableList<String> = ArrayList<String>()
        for (interval in request.intervals) {
            require(intervalRepository.existsById(interval)) { "Unsupported kline interval: " + interval }
            intervals.add(interval)
        }
        return intervals
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(BinanceMonthlyDiscoveryService::class.java) }
}
