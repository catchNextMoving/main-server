package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;

class ChartWindowFeatureGenerationServiceTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void explicitlyRequestedHistoricalSymbolShouldNotRequireCurrentTradingStatus() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        AtomicReference<String> symbolSql = new AtomicReference<>();
        AtomicReference<Map<String, Object>> symbolParameters = new AtomicReference<>();
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    symbolSql.set(sql);
                    symbolParameters.set(invocation.getArgument(1));
                }
                return List.of();
            });
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            mock(ChartWindowFeatureWriter.class), mock(ChartWindowFeatureWriteCoordinator.class)
        );

        service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(),
            List.of("DELISTEDUSDT"),
            List.of("USDT"),
            List.of("1d"),
            List.of(24),
            1,
            "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-01-02T00:00:00Z")
        ));

        assertThat(symbolSql.get()).contains("status = 'TRADING' or :symbolsEmpty = false");
        assertThat(symbolParameters.get().get("symbolsEmpty")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldProcessSymbolsInParallel() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(
                        new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
                        new ChartWindowFeatureSymbol(2L, "BINANCE", "SPOT", "ETHUSDT")
                    );
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                return candles(12);
            });

        BlockingWriter writer = new BlockingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(),
            List.of(),
            List.of(),
            List.of("1h"),
            List.of(12),
            2,
            "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        ));

        assertThat(result.selectedSymbolCount()).isEqualTo(2);
        assertThat(result.generatedWindowCount()).isEqualTo(2L);
        assertThat(result.affectedRowCount()).isEqualTo(2L);
        assertThat(result.skippedWindowCount()).isZero();
        assertThat(writer.maxActive()).isGreaterThan(1);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldSkipAlreadyCompleteWindows() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                return candles(12);
            });

        CompleteWriter writer = new CompleteWriter();
        ChartWindowFeatureCalculator calculator = spy(new ChartWindowFeatureCalculator());
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            calculator,
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(),
            List.of(),
            List.of(),
            List.of("1h"),
            List.of(12),
            1,
            "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        ));

        assertThat(result.selectedSymbolCount()).isEqualTo(1);
        assertThat(result.generatedWindowCount()).isZero();
        assertThat(result.affectedRowCount()).isZero();
        assertThat(result.skippedWindowCount()).isEqualTo(1L);
        assertThat(writer.upsertCallCount()).isZero();
        verifyNoInteractions(calculator);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void excludesOldSmallWindowsBeforeComputingTheirVectors() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0, String.class);
            if (sql.contains("from market_symbol")) {
                return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
            }
            if (sql.contains("limit 1")) return List.of(Instant.parse("2024-04-01T00:00:00Z"));
            return candles(Instant.parse("2024-04-25T01:00:00Z"), 167);
        });
        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureCalculator calculator = spy(new ChartWindowFeatureCalculator());
        var coordinator = spy(new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8));
        var service = new ChartWindowFeatureGenerationService(jdbcTemplate, calculator, writer,
            coordinator);
        var result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(), List.of(), List.of(), List.of("1h"), List.of(12, 144), 1, "chart-window-v1",
            Instant.parse("2024-05-01T00:00:00Z"), Instant.parse("2024-05-02T00:00:00Z")));
        assertThat(result.generatedWindowCount()).isEqualTo(8);
        assertThat(writer.rows()).allMatch(row -> row.windowEndTime().isAfter(Instant.parse("2024-05-01T00:00:00Z")));
        verify(calculator, times(8)).calculate(any(), anyString(), anyInt(), anyString(), any());
        verify(coordinator, times(1)).replaceAllMeasured(org.mockito.ArgumentMatchers.argThat(plan -> plan.size() == 2));
        assertThat(result.durations()).isNotNull();
        assertThat(result.durations().preparationMs()).isNotNegative();
        assertThat(result.durations().queueMs()).isNotNegative();
        assertThat(result.durations().writeMs()).isNotNegative();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldUseLookbackAndGlobalStrideForBoundaryWindows() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-04-30T00:00:00Z"));
                }
                return candles(Instant.parse("2024-04-30T13:00:00Z"), 35);
            });

        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(),
            List.of(),
            List.of(),
            List.of("1h"),
            List.of(12),
            1,
            "chart-window-v1",
            Instant.parse("2024-05-01T00:00:00Z"),
            Instant.parse("2024-05-02T00:00:00Z")
        ));

        assertThat(result.generatedWindowCount()).isEqualTo(6L);
        assertThat(writer.rows()).extracting(ChartWindowFeatureRow::windowStartTime)
            .containsExactly(
                Instant.parse("2024-04-30T16:00:00Z"),
                Instant.parse("2024-04-30T20:00:00Z"),
                Instant.parse("2024-05-01T00:00:00Z"),
                Instant.parse("2024-05-01T04:00:00Z"),
                Instant.parse("2024-05-01T08:00:00Z"),
                Instant.parse("2024-05-01T12:00:00Z")
            );
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldUseTwelveCandleStrideFromWindowSize48() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                return candles(180);
            });

        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(),
            List.of(),
            List.of(),
            List.of("1h"),
            List.of(48, 72, 96, 120, 144),
            1,
            "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        ));

        assertThat(result.generatedWindowCount()).isEqualTo(40L);
        assertThat(writer.rows()).filteredOn(row -> row.windowSize() == 48)
            .extracting(ChartWindowFeatureRow::windowStartTime)
            .startsWith(
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-01-01T12:00:00Z")
            );
        assertThat(writer.rows()).filteredOn(row -> row.windowSize() == 144).hasSize(4);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldLimitShortIntervalsToBtcAndEthSpotAndUsdMFutures() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(
                        new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
                        new ChartWindowFeatureSymbol(2L, "BINANCE", "USD_M_FUTURES", "ETHUSDT"),
                        new ChartWindowFeatureSymbol(3L, "BINANCE", "SPOT", "BNBUSDT"),
                        new ChartWindowFeatureSymbol(4L, "BINANCE", "COIN_M_FUTURES", "BTCUSDT")
                    );
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                return candles(Instant.parse("2024-01-01T00:00:00Z"), 12, 300L);
            });

        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(),
            List.of(),
            List.of(),
            List.of("5m"),
            List.of(12),
            1,
            "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        ));

        assertThat(result.selectedSymbolCount()).isEqualTo(2);
        assertThat(writer.rows()).extracting(ChartWindowFeatureRow::symbol)
            .containsExactlyInAnyOrder("BTCUSDT", "ETHUSDT");
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldRejectWindowContainingMissingCryptoCandle() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                List<ChartWindowFeatureCandle> candles = new java.util.ArrayList<>(
                    candles(Instant.parse("2024-01-01T00:00:00Z"), 12, 300L)
                );
                candles.remove(6);
                candles.add(candle(Instant.parse("2024-01-01T01:00:00Z"), 300L, 12));
                return candles;
            });

        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(), List.of(), List.of(), List.of("5m"), List.of(12), 1, "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        ));

        assertThat(result.generatedWindowCount()).isZero();
        assertThat(writer.rows()).isEmpty();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldSkipMisalignedCandleWithoutFailingTheJob() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                List<ChartWindowFeatureCandle> candles = new java.util.ArrayList<>(
                    candles(Instant.parse("2024-01-01T00:00:00Z"), 24, 300L)
                );
                candles.set(0, candle(Instant.parse("2024-01-01T00:00:01Z"), 300L, 0));
                return candles;
            });

        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(), List.of(), List.of(), List.of("5m"), List.of(12), 1, "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        ));

        assertThat(result.generatedWindowCount()).isPositive();
        assertThat(writer.rows()).allMatch(row -> !row.windowStartTime().equals(Instant.parse("2024-01-01T00:00:01Z")));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldRejectAContinuouslyShiftedSubsecondCandleGrid() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                return candles(Instant.parse("2024-01-01T00:00:00.001Z"), 24, 300L);
            });

        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        ChartWindowFeatureGenerationResult result = service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(), List.of(), List.of(), List.of("5m"), List.of(12), 1, "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-02-01T00:00:00Z")
        ));

        assertThat(result.generatedWindowCount()).isZero();
        assertThat(writer.rows()).isEmpty();
        assertThat(writer.replacements()).hasSize(1);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generateShouldSplitLongRequestsIntoUtcMonthsWithoutDuplicatingBoundaryOwnership() {
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        AtomicInteger candleQueryCount = new AtomicInteger();
        when(jdbcTemplate.query(anyString(), any(Map.class), any(RowMapper.class)))
            .thenAnswer(invocation -> {
                String sql = invocation.getArgument(0, String.class);
                if (sql.contains("from market_symbol")) {
                    return List.of(new ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"));
                }
                if (sql.contains("limit 1")) {
                    return List.of(Instant.parse("2024-01-01T00:00:00Z"));
                }
                candleQueryCount.incrementAndGet();
                Map<String, Object> parameters = invocation.getArgument(1, Map.class);
                Instant readEndTime = ((java.sql.Timestamp) parameters.get("endTime")).toInstant();
                return candles(readEndTime.minusSeconds(24L * 60L * 60L), 24);
            });

        CapturingWriter writer = new CapturingWriter();
        ChartWindowFeatureGenerationService service = new ChartWindowFeatureGenerationService(
            jdbcTemplate,
            new ChartWindowFeatureCalculator(),
            writer, new ChartWindowFeatureWriteCoordinator(new ChartWindowFeatureSymbolWriter(writer), 8)
        );

        service.generate(new ChartWindowFeatureGenerationRequest(
            List.of(), List.of(), List.of(), List.of("1h"), List.of(12), 1, "chart-window-v1",
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-03-01T00:00:00Z")
        ));

        assertThat(candleQueryCount).hasValue(2);
        assertThat(writer.replacements()).extracting(Replacement::startTime, Replacement::endTime)
            .containsExactly(
                org.assertj.core.groups.Tuple.tuple(
                    Instant.parse("2024-01-01T00:00:00Z"),
                    Instant.parse("2024-02-01T00:00:00Z")
                ),
                org.assertj.core.groups.Tuple.tuple(
                    Instant.parse("2024-02-01T00:00:00Z"),
                    Instant.parse("2024-03-01T00:00:00Z")
                )
            );
        assertThat(writer.replacements()).extracting(Replacement::includeLeadingOverlap)
            .containsExactly(true, false);
        assertThat(writer.rows()).extracting(ChartWindowFeatureRow::windowStartTime)
            .doesNotHaveDuplicates()
            .contains(Instant.parse("2024-01-31T16:00:00Z"));
        assertThat(writer.rows())
            .filteredOn(row -> row.windowStartTime().equals(Instant.parse("2024-01-31T16:00:00Z")))
            .allMatch(row -> row.windowEndTime().isAfter(Instant.parse("2024-02-01T00:00:00Z")));
    }

    private static List<ChartWindowFeatureCandle> candles(int count) {
        return candles(Instant.parse("2024-01-01T00:00:00Z"), count);
    }

    private static List<ChartWindowFeatureCandle> candles(Instant start, int count) {
        return candles(start, count, 3600L);
    }

    private static List<ChartWindowFeatureCandle> candles(Instant start, int count, long intervalSeconds) {
        return java.util.stream.IntStream.range(0, count)
            .mapToObj(index -> candle(start.plusSeconds(index * intervalSeconds), intervalSeconds, index))
            .toList();
    }

    private static ChartWindowFeatureCandle candle(Instant openTime, long intervalSeconds, int index) {
        BigDecimal open = BigDecimal.valueOf(100 + index);
        BigDecimal close = BigDecimal.valueOf(101 + index);
        return new ChartWindowFeatureCandle(
            openTime,
            openTime.plusSeconds(intervalSeconds - 1),
            open,
            close.add(BigDecimal.ONE),
            open.subtract(BigDecimal.ONE),
            close,
            BigDecimal.valueOf(1000 + index)
        );
    }

    private static final class CapturingWriter extends ChartWindowFeatureWriter {

        private final List<ChartWindowFeatureRow> rows = new java.util.ArrayList<>();
        private final List<Replacement> replacements = new java.util.ArrayList<>();

        CapturingWriter() {
            super(null);
        }

        @Override
        int replaceAll(
            int windowSize,
            long marketSymbolId,
            String interval,
            String featureVersion,
            ChartWindowFeatureTargetRange targetRange,
            List<ChartWindowFeatureRow> rows
        ) {
            replacements.add(new Replacement(
                targetRange.startTime(),
                targetRange.endTime(),
                targetRange.includeLeadingOverlap()
            ));
            this.rows.addAll(rows);
            return rows.size();
        }

        @Override
        RangeState inspectRange(
            int windowSize,
            long marketSymbolId,
            String interval,
            String featureVersion,
            ChartWindowFeatureTargetRange targetRange,
            List<ChartWindowFeatureKey> expectedRows
        ) {
            return new RangeState(false, false);
        }

        List<ChartWindowFeatureRow> rows() {
            return rows;
        }

        List<Replacement> replacements() {
            return replacements;
        }
    }

    private static final class BlockingWriter extends ChartWindowFeatureWriter {

        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger maxActive = new AtomicInteger();
        private final CountDownLatch entered = new CountDownLatch(2);

        BlockingWriter() {
            super(null);
        }

        @Override
        int replaceAll(
            int windowSize,
            long marketSymbolId,
            String interval,
            String featureVersion,
            ChartWindowFeatureTargetRange targetRange,
            List<ChartWindowFeatureRow> rows
        ) {
            int currentActive = active.incrementAndGet();
            maxActive.accumulateAndGet(currentActive, Math::max);
            entered.countDown();
            try {
                entered.await(1, TimeUnit.SECONDS);
                return rows.size();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for parallel writer calls.", exception);
            } finally {
                active.decrementAndGet();
            }
        }

        int maxActive() {
            return maxActive.get();
        }

        @Override
        RangeState inspectRange(
            int windowSize,
            long marketSymbolId,
            String interval,
            String featureVersion,
            ChartWindowFeatureTargetRange targetRange,
            List<ChartWindowFeatureKey> expectedRows
        ) {
            return new RangeState(false, false);
        }
    }

    private static final class CompleteWriter extends ChartWindowFeatureWriter {

        private final AtomicInteger upsertCallCount = new AtomicInteger();

        CompleteWriter() {
            super(null);
        }

        @Override
        int replaceAll(
            int windowSize,
            long marketSymbolId,
            String interval,
            String featureVersion,
            ChartWindowFeatureTargetRange targetRange,
            List<ChartWindowFeatureRow> rows
        ) {
            upsertCallCount.incrementAndGet();
            return rows.size();
        }

        @Override
        RangeState inspectRange(
            int windowSize,
            long marketSymbolId,
            String interval,
            String featureVersion,
            ChartWindowFeatureTargetRange targetRange,
            List<ChartWindowFeatureKey> expectedRows
        ) {
            return new RangeState(true, false);
        }

        int upsertCallCount() {
            return upsertCallCount.get();
        }
    }

    private record Replacement(
        Instant startTime,
        Instant endTime,
        boolean includeLeadingOverlap
    ) {
    }
}
