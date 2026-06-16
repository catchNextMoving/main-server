package wcwdfu.weasel.batch.binance.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.batch.binance.infra.BinanceZipDownloader;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceKlineIngestionServiceTest {

    private final BinancePublicDataUrlBuilder urlBuilder = Mockito.mock(BinancePublicDataUrlBuilder.class);
    private final BinanceZipDownloader downloader = Mockito.mock(BinanceZipDownloader.class);
    private final BinanceKlineZipParser parser = Mockito.mock(BinanceKlineZipParser.class);
    private final BinanceKlineCandleWriter candleWriter = Mockito.mock(BinanceKlineCandleWriter.class);
    private final BinanceMarketSymbolResolver marketSymbolResolver = Mockito.mock(BinanceMarketSymbolResolver.class);
    private final KlineIntervalRepository intervalRepository = Mockito.mock(KlineIntervalRepository.class);
    private final MarketDataFileRepository dataFileRepository = Mockito.mock(MarketDataFileRepository.class);

    private final BinanceKlineIngestionService service = new BinanceKlineIngestionService(
        urlBuilder,
        downloader,
        parser,
        candleWriter,
        marketSymbolResolver,
        intervalRepository,
        dataFileRepository
    );

    @Test
    void failedDownloadShouldMarkFileAsFailedAndSaveIt() {
        MarketDataFile dataFile = dataFile();
        when(intervalRepository.existsById("1h")).thenReturn(true);
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataFileRepository.save(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(downloader.download(dataFile.getSourceUrl())).thenThrow(new IllegalStateException("download failed"));

        assertThatThrownBy(() -> service.ingest(dataFile))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("download failed");

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.FAILED);
        verify(dataFileRepository).save(dataFile);
    }

    @Test
    void ingestionServiceShouldNotWrapWholeFileProcessingInRollbackTransaction() throws Exception {
        Method ingestDataFile = BinanceKlineIngestionService.class.getDeclaredMethod("ingest", MarketDataFile.class);

        assertThat(ingestDataFile.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void candleWriterShouldKeepBatchUpsertTransactional() throws Exception {
        Method upsertAll = BinanceKlineCandleWriter.class.getDeclaredMethod(
            "upsertAll",
            Long.class,
            String.class,
            Long.class,
            List.class
        );

        assertThat(upsertAll.isAnnotationPresent(Transactional.class)).isTrue();
    }

    private MarketDataFile dataFile() {
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        return new MarketDataFile(
            symbol,
            MarketDataType.KLINES,
            "1h",
            MarketDataPeriodType.MONTHLY,
            LocalDate.parse("2024-01-01"),
            "https://data.binance.vision/data/spot/monthly/klines/BTCUSDT/1h/BTCUSDT-1h-2024-01.zip"
        );
    }
}
