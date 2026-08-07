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
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.dto.MultiScaleChartWindowFeatureGenerationRequest;

@Service
public class MultiScaleChartWindowFeatureGenerationService {

    private static final int WINDOW_STRIDE = 12;

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final MultiScaleChartWindowFeatureCalculator calculator;
    private final MultiScaleChartWindowFeatureWriter writer;

    public MultiScaleChartWindowFeatureGenerationService(
        NamedParameterJdbcTemplate jdbcTemplate,
        MultiScaleChartWindowFeatureCalculator calculator,
        MultiScaleChartWindowFeatureWriter writer
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.calculator = calculator;
        this.writer = writer;
    }

    public ChartWindowFeatureGenerationResult generate(MultiScaleChartWindowFeatureGenerationRequest request) {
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
                                "Failed to generate multi-scale chart window features for symbol: " + symbol.symbol(),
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
        MultiScaleChartWindowFeatureGenerationRequest request
    ) {
        long generatedWindowCount = 0L;
        long affectedRowCount = 0L;
        long skippedWindowCount = 0L;
        for (String interval : request.intervals()) {
            Instant anchorOpenTime = findFirstCandleOpenTime(symbol.id(), interval);
            if (anchorOpenTime == null) {
                continue;
            }
            List<ChartWindowFeatureCandle> candles = findCandles(
                symbol.id(),
                interval,
                readStartTime(interval, request),
                request.endTime()
            );
            for (int rawWindowSize : request.rawWindowSizes()) {
                List<MultiScaleChartWindowFeatureRow> rows = buildRows(
                    symbol,
                    interval,
                    rawWindowSize,
                    request.embeddingResolution(),
                    request.featureVersion(),
                    candles,
                    anchorOpenTime,
                    request.startTime(),
                    request.endTime()
                );
                if (rows.isEmpty()) {
                    continue;
                }
                if (isAlreadyComplete(symbol, interval, rawWindowSize, request, rows.size())) {
                    skippedWindowCount += rows.size();
                    continue;
                }
                generatedWindowCount += rows.size();
                affectedRowCount += writer.insertAll(rows);
            }
        }
        return new SymbolGenerationResult(generatedWindowCount, affectedRowCount, skippedWindowCount);
    }

    private boolean isAlreadyComplete(
        ChartWindowFeatureSymbol symbol,
        String interval,
        int rawWindowSize,
        MultiScaleChartWindowFeatureGenerationRequest request,
        int expectedWindowCount
    ) {
        return writer.countExisting(
            symbol.id(),
            interval,
            rawWindowSize,
            request.embeddingResolution(),
            request.featureVersion(),
            request.startTime(),
            request.endTime()
        ) >= expectedWindowCount;
    }

    private List<MultiScaleChartWindowFeatureRow> buildRows(
        ChartWindowFeatureSymbol symbol,
        String interval,
        int rawWindowSize,
        int embeddingResolution,
        String featureVersion,
        List<ChartWindowFeatureCandle> candles,
        Instant anchorOpenTime,
        Instant targetStartTime,
        Instant targetEndTime
    ) {
        if (candles.size() < rawWindowSize) {
            return List.of();
        }
        Duration intervalDuration = intervalDuration(interval);
        int[] discontinuityPrefix = discontinuityPrefix(candles, intervalDuration);
        List<MultiScaleChartWindowFeatureRow> rows = new ArrayList<>();
        int start = firstStrideAlignedStartIndex(
            anchorOpenTime,
            candles.get(0).openTime(),
            intervalDuration,
            WINDOW_STRIDE
        );
        for (; start + rawWindowSize <= candles.size(); start += WINDOW_STRIDE) {
            if (!isContinuous(discontinuityPrefix, start, start + rawWindowSize - 1)) {
                continue;
            }
            List<ChartWindowFeatureCandle> windowCandles = candles.subList(start, start + rawWindowSize);
            MultiScaleChartWindowFeatureRow row = calculator.calculate(
                symbol,
                interval,
                rawWindowSize,
                embeddingResolution,
                featureVersion,
                windowCandles
            );
            if (overlapsTarget(row, targetStartTime, targetEndTime)) {
                rows.add(row);
            }
        }
        return rows;
    }

    private int[] discontinuityPrefix(List<ChartWindowFeatureCandle> candles, Duration intervalDuration) {
        int[] prefix = new int[candles.size()];
        for (int index = 1; index < candles.size(); index++) {
            Duration actualGap = Duration.between(candles.get(index - 1).openTime(), candles.get(index).openTime());
            prefix[index] = prefix[index - 1] + (actualGap.equals(intervalDuration) ? 0 : 1);
        }
        return prefix;
    }

    private boolean isContinuous(int[] discontinuityPrefix, int startIndex, int endIndex) {
        return discontinuityPrefix[endIndex] - discontinuityPrefix[startIndex] == 0;
    }

    private List<ChartWindowFeatureSymbol> findSymbols(MultiScaleChartWindowFeatureGenerationRequest request) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("marketTypesEmpty", request.marketTypes().isEmpty());
        parameters.put("marketTypes", nonEmpty(request.marketTypes().stream().map(Enum::name).toList()));
        parameters.put("symbolsEmpty", request.symbols().isEmpty());
        parameters.put("symbols", nonEmpty(request.symbols()));
        parameters.put("quoteAssetsEmpty", request.quoteAssets().isEmpty());
        parameters.put("quoteAssets", nonEmpty(request.quoteAssets()));

        return jdbcTemplate.query("""
            select id, exchange, market_type, symbol
            from market_symbol
            where exchange = 'BINANCE'
              and status = 'TRADING'
              and (:marketTypesEmpty = true or market_type in (:marketTypes))
              and (:symbolsEmpty = true or symbol in (:symbols))
              and (:quoteAssetsEmpty = true or quote_asset in (:quoteAssets))
            order by market_type, symbol
            """, parameters, new SymbolRowMapper());
    }

    private List<String> nonEmpty(List<String> values) {
        return values.isEmpty() ? List.of("__NO_FILTER__") : values;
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
            select open_time, close_time, open_price, high_price, low_price, close_price, quote_asset_volume
            from kline_candle
            where market_symbol_id = :marketSymbolId
              and interval_code = :interval
              and open_time >= :startTime
              and open_time < :endTime
            order by open_time asc
            """, parameters, new CandleRowMapper());
    }

    private Instant findFirstCandleOpenTime(long marketSymbolId, String interval) {
        Map<String, Object> parameters = Map.of("marketSymbolId", marketSymbolId, "interval", interval);
        List<Instant> openTimes = jdbcTemplate.query("""
            select open_time
            from kline_candle
            where market_symbol_id = :marketSymbolId
              and interval_code = :interval
            order by open_time asc
            limit 1
            """, parameters, (rs, rowNum) -> rs.getTimestamp("open_time").toInstant());
        return openTimes.isEmpty() ? null : openTimes.get(0);
    }

    private Instant readStartTime(String interval, MultiScaleChartWindowFeatureGenerationRequest request) {
        int maxRawWindowSize = request.rawWindowSizes().stream()
            .mapToInt(Integer::intValue)
            .max()
            .orElseThrow(() -> new IllegalArgumentException("raw-window-sizes must not be empty."));
        return request.startTime().minus(intervalDuration(interval).multipliedBy(maxRawWindowSize - 1L));
    }

    private int firstStrideAlignedStartIndex(
        Instant anchorOpenTime,
        Instant firstOpenTime,
        Duration intervalDuration,
        int stride
    ) {
        long secondsFromAnchor = Duration.between(anchorOpenTime, firstOpenTime).getSeconds();
        long intervalSeconds = intervalDuration.getSeconds();
        if (secondsFromAnchor < 0 || secondsFromAnchor % intervalSeconds != 0) {
            throw new IllegalStateException("Candle open time is not aligned to interval duration.");
        }
        long remainder = secondsFromAnchor / intervalSeconds % stride;
        return remainder == 0 ? 0 : (int) (stride - remainder);
    }

    private boolean overlapsTarget(
        MultiScaleChartWindowFeatureRow row,
        Instant targetStartTime,
        Instant targetEndTime
    ) {
        return row.windowEndTime().isAfter(targetStartTime) && row.windowStartTime().isBefore(targetEndTime);
    }

    private Duration intervalDuration(String interval) {
        return switch (interval) {
            case "1h" -> Duration.ofHours(1);
            case "4h" -> Duration.ofHours(4);
            case "1d" -> Duration.ofDays(1);
            case "3d" -> Duration.ofDays(3);
            case "1w" -> Duration.ofDays(7);
            default -> throw new IllegalArgumentException("Unsupported interval: " + interval);
        };
    }

    private ExecutorService newExecutor(int workerCount) {
        AtomicInteger threadNumber = new AtomicInteger();
        ThreadFactory threadFactory = task -> {
            Thread thread = new Thread(task);
            thread.setName("multi-scale-chart-window-feature-" + threadNumber.incrementAndGet());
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
                throw new IllegalStateException("Interrupted while generating multi-scale chart features.", exception);
            } catch (ExecutionException exception) {
                cancel(futures);
                Throwable cause = exception.getCause();
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                throw new IllegalStateException("Failed to generate multi-scale chart features.", cause);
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
