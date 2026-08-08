package wcwdfu.weasel.batch.search.feature;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationResult;

@Service
public class ChartWindowFeatureGenerationService {

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ChartWindowFeatureCalculator calculator;
    private final ChartWindowFeatureWriter writer;

    public ChartWindowFeatureGenerationService(
        NamedParameterJdbcTemplate jdbcTemplate,
        ChartWindowFeatureCalculator calculator,
        ChartWindowFeatureWriter writer
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.calculator = calculator;
        this.writer = writer;
    }

    public ChartWindowFeatureGenerationResult generate(ChartWindowFeatureGenerationRequest request) {
        List<ChartWindowFeatureSymbol> symbols = findSymbols(request);
        if (symbols.isEmpty()) {
            return new ChartWindowFeatureGenerationResult(0, 0L, 0L, 0L);
        }

        LongAdder generatedWindowCount = new LongAdder();
        LongAdder affectedRowCount = new LongAdder();
        LongAdder skippedWindowCount = new LongAdder();
        int workerCount = Math.min(request.workerCount(), symbols.size());
        ExecutorService executor = newExecutor(workerCount);
        AtomicInteger nextSymbolIndex = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>(workerCount);

        try {
            for (int workerIndex = 0; workerIndex < workerCount; workerIndex++) {
                futures.add(executor.submit(() -> {
                    while (true) {
                        int symbolIndex = nextSymbolIndex.getAndIncrement();
                        if (symbolIndex >= symbols.size()) {
                            return;
                        }
                        ChartWindowFeatureSymbol symbol = symbols.get(symbolIndex);
                        try {
                            SymbolGenerationResult result = generateSymbol(symbol, request);
                            generatedWindowCount.add(result.generatedWindowCount());
                            affectedRowCount.add(result.affectedRowCount());
                            skippedWindowCount.add(result.skippedWindowCount());
                        } catch (RuntimeException exception) {
                            throw new IllegalStateException(
                                "Failed to generate chart window features for symbol: " + symbol.symbol(),
                                exception
                            );
                        }
                    }
                }));
            }
            waitFor(futures);
        } finally {
            shutdown(executor);
        }

        return new ChartWindowFeatureGenerationResult(
            symbols.size(),
            generatedWindowCount.sum(),
            affectedRowCount.sum(),
            skippedWindowCount.sum()
        );
    }

    private SymbolGenerationResult generateSymbol(
        ChartWindowFeatureSymbol symbol,
        ChartWindowFeatureGenerationRequest request
    ) {
        long generatedWindowCount = 0L;
        long affectedRowCount = 0L;
        long skippedWindowCount = 0L;
        for (String interval : request.intervals()) {
            if (!supports(symbol, interval, request.windowSizes())) {
                continue;
            }
            Instant anchorOpenTime = findFirstCandleOpenTime(symbol.id(), interval);
            if (anchorOpenTime == null) {
                continue;
            }
            List<ChartWindowFeatureCandle> candles = findCandles(symbol.id(), interval, readStartTime(interval, request), request.endTime());
            for (int windowSize : request.windowSizes()) {
                if (!ChartWindowFeaturePolicy.supports(interval, windowSize)) {
                    continue;
                }
                List<ChartWindowFeatureRow> rows = buildRows(
                    symbol,
                    interval,
                    windowSize,
                    request.featureVersion(),
                    candles,
                    anchorOpenTime,
                    request.startTime(),
                    request.endTime()
                );
                if (rows.isEmpty()) {
                    continue;
                }
                if (isAlreadyComplete(symbol, interval, windowSize, request, rows.size())) {
                    skippedWindowCount += rows.size();
                    continue;
                }
                generatedWindowCount += rows.size();
                affectedRowCount += writer.upsertAll(windowSize, rows);
            }
        }
        return new SymbolGenerationResult(generatedWindowCount, affectedRowCount, skippedWindowCount);
    }

    private boolean isAlreadyComplete(
        ChartWindowFeatureSymbol symbol,
        String interval,
        int windowSize,
        ChartWindowFeatureGenerationRequest request,
        int expectedWindowCount
    ) {
        return writer.countExisting(
            windowSize,
            symbol.id(),
            interval,
            request.featureVersion(),
            request.startTime(),
            request.endTime()
        ) >= expectedWindowCount;
    }

    private ExecutorService newExecutor(int workerCount) {
        AtomicInteger threadNumber = new AtomicInteger();
        ThreadFactory threadFactory = task -> {
            Thread thread = new Thread(task);
            thread.setName("chart-window-feature-" + threadNumber.incrementAndGet());
            return thread;
        };
        return Executors.newFixedThreadPool(workerCount, threadFactory);
    }

    private void waitFor(List<Future<?>> futures) {
        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (InterruptedException exception) {
                cancel(futures);
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while generating chart window features.", exception);
            } catch (ExecutionException exception) {
                cancel(futures);
                Throwable cause = exception.getCause();
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                throw new IllegalStateException("Failed to generate chart window features.", cause);
            }
        }
    }

    private void cancel(List<Future<?>> futures) {
        for (Future<?> future : futures) {
            future.cancel(true);
        }
    }

    private void shutdown(ExecutorService executor) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private List<ChartWindowFeatureSymbol> findSymbols(ChartWindowFeatureGenerationRequest request) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("marketTypesEmpty", request.marketTypes().isEmpty());
        parameters.put("marketTypes", nonEmpty(request.marketTypes().stream().map(Enum::name).toList()));
        parameters.put("symbolsEmpty", request.symbols().isEmpty());
        parameters.put("symbols", nonEmpty(request.symbols()));
        parameters.put("quoteAssetsEmpty", request.quoteAssets().isEmpty());
        parameters.put("quoteAssets", nonEmpty(request.quoteAssets()));

        return jdbcTemplate.query("""
            select
                id,
                exchange,
                market_type,
                symbol
            from market_symbol
            where exchange = 'BINANCE'
              and status = 'TRADING'
              and (:marketTypesEmpty = true or market_type in (:marketTypes))
              and (:symbolsEmpty = true or symbol in (:symbols))
              and (:quoteAssetsEmpty = true or quote_asset in (:quoteAssets))
            order by market_type, symbol
            """, parameters, new SymbolRowMapper()).stream()
            .filter(symbol -> request.intervals().stream()
                .anyMatch(interval -> supports(symbol, interval, request.windowSizes())))
            .toList();
    }

    private boolean supports(ChartWindowFeatureSymbol symbol, String interval, List<Integer> windowSizes) {
        return ChartWindowFeaturePolicy.supportsSymbol(interval, symbol.marketType(), symbol.symbol())
            && windowSizes.stream().anyMatch(windowSize -> ChartWindowFeaturePolicy.supports(interval, windowSize));
    }

    private List<String> nonEmpty(List<String> values) {
        if (values.isEmpty()) {
            return List.of("__NO_FILTER__");
        }
        return values;
    }

    private List<ChartWindowFeatureCandle> findCandles(
        long marketSymbolId,
        String interval,
        Instant startTime,
        Instant endTime
    ) {
        Map<String, Object> parameters = Map.of(
            "marketSymbolId", marketSymbolId,
            "interval", interval,
            "startTime", Timestamp.from(startTime),
            "endTime", Timestamp.from(endTime)
        );
        return jdbcTemplate.query("""
            select
                open_time,
                close_time,
                open_price,
                high_price,
                low_price,
                close_price,
                quote_asset_volume
            from kline_candle
            where market_symbol_id = :marketSymbolId
              and interval_code = :interval
              and open_time >= :startTime
              and open_time < :endTime
            order by open_time asc
            """, parameters, new CandleRowMapper());
    }

    private Instant findFirstCandleOpenTime(long marketSymbolId, String interval) {
        Map<String, Object> parameters = Map.of(
            "marketSymbolId", marketSymbolId,
            "interval", interval
        );
        List<Instant> openTimes = jdbcTemplate.query("""
            select open_time
            from kline_candle
            where market_symbol_id = :marketSymbolId
              and interval_code = :interval
            order by open_time asc
            limit 1
            """, parameters, (rs, rowNum) -> rs.getTimestamp("open_time").toInstant());
        if (openTimes.isEmpty()) {
            return null;
        }
        return openTimes.get(0);
    }

    private List<ChartWindowFeatureRow> buildRows(
        ChartWindowFeatureSymbol symbol,
        String interval,
        int windowSize,
        String featureVersion,
        List<ChartWindowFeatureCandle> candles,
        Instant anchorOpenTime,
        Instant targetStartTime,
        Instant targetEndTime
    ) {
        if (candles.size() < windowSize) {
            return List.of();
        }
        int stride = ChartWindowFeaturePolicy.stride(windowSize);
        List<ChartWindowFeatureRow> rows = new ArrayList<>();
        for (int start = 0; start + windowSize <= candles.size(); start++) {
            if (!isStrideAligned(anchorOpenTime, candles.get(start).openTime(), interval, stride)) {
                continue;
            }
            List<ChartWindowFeatureCandle> windowCandles = candles.subList(start, start + windowSize);
            if (!hasContinuousOpenTimes(windowCandles, interval)) {
                continue;
            }
            ChartWindowFeatureRow row = calculator.calculate(
                symbol,
                interval,
                windowSize,
                featureVersion,
                windowCandles
            );
            if (overlapsTarget(row, targetStartTime, targetEndTime)) {
                rows.add(row);
            }
        }
        return rows;
    }

    private Instant readStartTime(String interval, ChartWindowFeatureGenerationRequest request) {
        int maxWindowSize = ChartWindowFeaturePolicy.maxWindowSize(interval, request.windowSizes());
        return request.startTime().minus(intervalDuration(interval).multipliedBy(maxWindowSize - 1L));
    }

    private boolean hasContinuousOpenTimes(List<ChartWindowFeatureCandle> candles, String interval) {
        Duration expectedDuration = intervalDuration(interval);
        for (int index = 1; index < candles.size(); index++) {
            Duration actualDuration = Duration.between(
                candles.get(index - 1).openTime(),
                candles.get(index).openTime()
            );
            if (!expectedDuration.equals(actualDuration)) {
                return false;
            }
        }
        return true;
    }

    private boolean isStrideAligned(
        Instant anchorOpenTime,
        Instant windowStartTime,
        String interval,
        int stride
    ) {
        long secondsFromAnchor = Duration.between(anchorOpenTime, windowStartTime).getSeconds();
        long intervalSeconds = intervalDuration(interval).getSeconds();
        if (secondsFromAnchor < 0 || secondsFromAnchor % intervalSeconds != 0) {
            return false;
        }
        return (secondsFromAnchor / intervalSeconds) % stride == 0;
    }

    private boolean overlapsTarget(ChartWindowFeatureRow row, Instant targetStartTime, Instant targetEndTime) {
        return row.windowEndTime().isAfter(targetStartTime) && row.windowStartTime().isBefore(targetEndTime);
    }

    private Duration intervalDuration(String interval) {
        return ChartWindowFeaturePolicy.intervalDuration(interval);
    }

    private record SymbolGenerationResult(
        long generatedWindowCount,
        long affectedRowCount,
        long skippedWindowCount
    ) {
    }

    private static final class SymbolRowMapper implements RowMapper<ChartWindowFeatureSymbol> {
        @Override
        public ChartWindowFeatureSymbol mapRow(ResultSet rs, int rowNum) throws SQLException {
            return new ChartWindowFeatureSymbol(
                rs.getLong("id"),
                rs.getString("exchange"),
                rs.getString("market_type"),
                rs.getString("symbol")
            );
        }
    }

    private static final class CandleRowMapper implements RowMapper<ChartWindowFeatureCandle> {
        @Override
        public ChartWindowFeatureCandle mapRow(ResultSet rs, int rowNum) throws SQLException {
            return new ChartWindowFeatureCandle(
                rs.getTimestamp("open_time").toInstant(),
                rs.getTimestamp("close_time").toInstant(),
                rs.getBigDecimal("open_price"),
                rs.getBigDecimal("high_price"),
                rs.getBigDecimal("low_price"),
                rs.getBigDecimal("close_price"),
                rs.getBigDecimal("quote_asset_volume")
            );
        }
    }
}
