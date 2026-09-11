package wcwdfu.weasel.batch.binance.recovery.manifest;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask;
import wcwdfu.weasel.market.recovery.infra.HistoricalMonthRecoveryTaskRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
@RequiredArgsConstructor
public class HistoricalMonthRecoveryManifestWriter {

    private final BinanceMarketSymbolResolver marketSymbolResolver;
    private final BinancePublicDataUrlBuilder urlBuilder;
    private final MarketDataFileRepository dataFileRepository;
    private final HistoricalMonthRecoveryTaskRepository taskRepository;

    @Transactional
    public HistoricalMonthRecoveryTaskRegistration register(
        HistoricalMonthRecoveryRequest request,
        MarketType marketType,
        String symbol,
        String quoteAsset,
        Set<String> availableIntervals
    ) {
        MarketSymbol marketSymbol = marketSymbolResolver.findOrCreateHistorical(marketType, symbol, quoteAsset);
        LocalDate periodStart = request.targetMonth().atDay(1);
        List<MarketDataFile> files = new ArrayList<>();
        for (String interval : BinanceJobProperties.TARGET_INTERVALS) {
            if (!availableIntervals.contains(interval)) continue;
            files.add(dataFileRepository
                .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                    marketSymbol.getId(),
                    MarketDataType.KLINES,
                    interval,
                    MarketDataPeriodType.MONTHLY,
                    periodStart
                )
                .orElseGet(() -> dataFileRepository.save(new MarketDataFile(
                    marketSymbol,
                    MarketDataType.KLINES,
                    interval,
                    MarketDataPeriodType.MONTHLY,
                    periodStart,
                    urlBuilder.buildMonthlyKlineZipUrl(marketType, symbol, interval, request.targetMonth())
                ))));
        }

        var existingTask = taskRepository.findByMarketSymbolIdAndTargetMonth(marketSymbol.getId(), periodStart);
        boolean sourceComplete = files.size() == BinanceJobProperties.TARGET_INTERVALS.size();
        boolean allImported = sourceComplete && files.stream()
            .allMatch(file -> file.getStatus() == MarketDataFileStatus.IMPORTED);
        if (existingTask.isEmpty() && allImported) {
            return new HistoricalMonthRecoveryTaskRegistration(null, false, false);
        }

        HistoricalMonthRecoveryTask task = existingTask.orElseGet(() -> new HistoricalMonthRecoveryTask(
            marketSymbol,
            request.targetMonth(),
            BinanceJobProperties.TARGET_INTERVALS.size()
        ));
        task.refreshSourceManifest(files.size());
        task = taskRepository.save(task);
        return new HistoricalMonthRecoveryTaskRegistration(
            task.getId(),
            existingTask.isEmpty(),
            !sourceComplete
        );
    }
}
