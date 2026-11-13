package wcwdfu.weasel.batch.search.feature.generation

import org.assertj.core.api.Assertions
import org.assertj.core.groups.Tuple
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatcher
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.market.collection.domain.FeatureStageDurations
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.function.IntBinaryOperator
import java.util.function.IntFunction
import java.util.function.Predicate
import java.util.stream.IntStream

class ChartWindowFeatureGenerationServiceTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = ["single", "parallel", "deferred"])
    fun generationShouldSkipIntervalsWithoutCompleteCandles(mode: String) {
        val jdbcTemplate = Mockito.mock(NamedParameterJdbcTemplate::class.java)
        val symbols = mutableListOf(ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"))
        if (mode == "parallel") symbols.add(ChartWindowFeatureSymbol(2L, "BINANCE", "USD_M_FUTURES", "ETHUSDT"))
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(),
                org.mockito.kotlin.any<RowMapper<Any>>()
            )
        ).thenAnswer { invocation ->
            val sql = invocation.getArgument<String>(0)
            when {
                sql.contains("from market_symbol") -> symbols
                sql.contains("limit 1") -> mutableListOf<Instant>()
                else -> throw AssertionError("Candle ranges without an anchor must not be queried")
            }
        }
        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate, ChartWindowFeatureCalculator(), writer,
            ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )
        val request = ChartWindowFeatureGenerationRequest(
            mutableListOf(), mutableListOf(), mutableListOf(), mutableListOf("5m"), mutableListOf(12),
            2, "chart-window-v1", Instant.parse("2024-01-01T00:00:00Z"), Instant.parse("2024-02-01T00:00:00Z")
        )
        val result = if (mode == "deferred") {
            ChartWindowFeatureBatchSession({ _, _ -> throw AssertionError("Empty intervals must not be written") }, 1, 1, 100).use {
                service.generateDeferred(request, it).get(5, TimeUnit.SECONDS)
            }
        } else service.generate(request)!!

        Assertions.assertThat(result.selectedSymbolCount).isEqualTo(symbols.size)
        Assertions.assertThat(result.generatedWindowCount).isZero()
        Assertions.assertThat(result.affectedRowCount).isZero()
        Assertions.assertThat(writer.replacements()).isEmpty()
    }

    @Test
    fun generationShouldProcessAvailableIntervalsWhenAnotherIntervalHasNoCandles() {
        val jdbcTemplate = Mockito.mock(NamedParameterJdbcTemplate::class.java)
        val start = Instant.parse("2024-01-01T00:00:00Z")
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(),
                org.mockito.kotlin.any<RowMapper<Any>>()
            )
        ).thenAnswer { invocation ->
            val sql = invocation.getArgument<String>(0)
            val parameters = invocation.getArgument<MutableMap<String, Any?>>(1)
            when {
                sql.contains("from market_symbol") -> mutableListOf(ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"))
                sql.contains("limit 1") && parameters["interval"] == "5m" -> mutableListOf<Instant>()
                sql.contains("limit 1") -> mutableListOf(start)
                else -> {
                    Assertions.assertThat(parameters["interval"]).isEqualTo("1h")
                    candles(start, 12)
                }
            }
        }
        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate, ChartWindowFeatureCalculator(), writer,
            ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(ChartWindowFeatureGenerationRequest(
            mutableListOf(), mutableListOf(), mutableListOf(), mutableListOf("5m", "1h"), mutableListOf(12),
            1, "chart-window-v1", start, Instant.parse("2024-01-02T00:00:00Z")
        ))!!

        Assertions.assertThat(result.generatedWindowCount).isEqualTo(1L)
        Assertions.assertThat(result.affectedRowCount).isEqualTo(1L)
        Assertions.assertThat(writer.rows()).hasSize(1)
        Assertions.assertThat(writer.rows().single().interval).isEqualTo("1h")
    }

    @Test
    fun explicitlyRequestedHistoricalSymbolShouldNotRequireCurrentTradingStatus() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        val symbolSql = AtomicReference<String?>()
        val symbolParameters = AtomicReference<MutableMap<String, Any?>?>()
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    symbolSql.set(sql)
                    symbolParameters.set(invocation.getArgument<MutableMap<String, Any?>?>(1))
                }
                mutableListOf<Any>()
            })
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            Mockito.mock<ChartWindowFeatureWriter>(ChartWindowFeatureWriter::class.java),
            Mockito.mock<ChartWindowFeatureWriteCoordinator>(ChartWindowFeatureWriteCoordinator::class.java)
        )

        service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>("DELISTEDUSDT"),
                mutableListOf<String>("USDT"),
                mutableListOf<String>("1d"),
                mutableListOf<Int>(24),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-01-02T00:00:00Z")
            )
        )

        Assertions.assertThat(symbolSql.get()).contains("status = 'TRADING' or :symbolsEmpty = false")
        Assertions.assertThat<Any?>(symbolParameters.get()!!.get("symbolsEmpty")).isEqualTo(false)
    }

    @Test
    fun generateShouldProcessSymbolsInParallel() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
                        ChartWindowFeatureSymbol(2L, "BINANCE", "SPOT", "ETHUSDT")
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                candles(12)
            })

        val writer = BlockingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("1h"),
                mutableListOf<Int>(12),
                2,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-02-01T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.selectedSymbolCount).isEqualTo(2)
        Assertions.assertThat(result.generatedWindowCount).isEqualTo(2L)
        Assertions.assertThat(result.affectedRowCount).isEqualTo(2L)
        Assertions.assertThat(result.skippedWindowCount).isZero()
        Assertions.assertThat(writer.maxActive()).isGreaterThan(1)
    }

    @Test
    fun generateShouldSkipAlreadyCompleteWindows() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(
                            1L,
                            "BINANCE",
                            "SPOT",
                            "BTCUSDT"
                        )
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                candles(12)
            })

        val writer = CompleteWriter()
        val calculator = Mockito.spy<ChartWindowFeatureCalculator?>(ChartWindowFeatureCalculator())
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            calculator,
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("1h"),
                mutableListOf<Int>(12),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-02-01T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.selectedSymbolCount).isEqualTo(1)
        Assertions.assertThat(result.generatedWindowCount).isZero()
        Assertions.assertThat(result.affectedRowCount).isZero()
        Assertions.assertThat(result.skippedWindowCount).isEqualTo(1L)
        Assertions.assertThat(writer.upsertCallCount()).isZero()
        Mockito.verifyNoInteractions(calculator)
    }

    @Test
    fun excludesOldSmallWindowsBeforeComputingTheirVectors() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val sql = invocation.getArgument<String?>(0, String::class.java)
            if (sql.contains("from market_symbol")) {
                return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                    ChartWindowFeatureSymbol(
                        1L,
                        "BINANCE",
                        "SPOT",
                        "BTCUSDT"
                    )
                )
            }
            if (sql.contains("limit 1")) return@Answer java.util.List.of<Instant>(Instant.parse("2024-04-01T00:00:00Z"))
            candles(Instant.parse("2024-04-25T01:00:00Z"), 167)
        })
        val writer = CapturingWriter()
        val calculator = Mockito.spy<ChartWindowFeatureCalculator?>(ChartWindowFeatureCalculator())
        val coordinator = Mockito.spy<ChartWindowFeatureWriteCoordinator?>(
            ChartWindowFeatureWriteCoordinator(
                ChartWindowFeatureSymbolWriter(writer),
                8
            )
        )
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate, calculator, writer,
            coordinator
        )
        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("1h"),
                mutableListOf<Int>(12, 144),
                1,
                "chart-window-v1",
                Instant.parse("2024-05-01T00:00:00Z"),
                Instant.parse("2024-05-02T00:00:00Z")
            )
        )
        Assertions.assertThat(result!!.generatedWindowCount).isEqualTo(8)
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .allMatch(Predicate { row: ChartWindowFeatureRow -> row.windowEndTime!!.isAfter(Instant.parse("2024-05-01T00:00:00Z")) })
        Mockito.verify<ChartWindowFeatureCalculator>(calculator, Mockito.times(8)).calculate(
            org.mockito.kotlin.anyOrNull<ChartWindowFeatureSymbol>(),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyInt(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<MutableList<ChartWindowFeatureCandle>>()
        )
        Mockito.verify<ChartWindowFeatureWriteCoordinator>(coordinator, Mockito.times(1)).replaceAllMeasured(
            org.mockito.kotlin.argThat<MutableList<ChartWindowFeatureReplacement>>(ArgumentMatcher { plan: MutableList<ChartWindowFeatureReplacement>? -> plan!!.size == 2 })
        )
        Assertions.assertThat<FeatureStageDurations?>(result.durations).isNotNull()
        Assertions.assertThat(result.durations!!.preparationMs).isNotNegative()
        Assertions.assertThat(result.durations.queueMs).isNotNegative()
        Assertions.assertThat(result.durations.writeMs).isNotNegative()
    }

    @Test
    fun generateShouldUseLookbackAndGlobalStrideForBoundaryWindows() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(
                            1L,
                            "BINANCE",
                            "SPOT",
                            "BTCUSDT"
                        )
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-04-30T00:00:00Z"))
                }
                candles(Instant.parse("2024-04-30T13:00:00Z"), 35)
            })

        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("1h"),
                mutableListOf<Int>(12),
                1,
                "chart-window-v1",
                Instant.parse("2024-05-01T00:00:00Z"),
                Instant.parse("2024-05-02T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.generatedWindowCount).isEqualTo(6L)
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .extracting<Instant?, RuntimeException?>(ChartWindowFeatureRow::windowStartTime)
            .containsExactly(
                Instant.parse("2024-04-30T16:00:00Z"),
                Instant.parse("2024-04-30T20:00:00Z"),
                Instant.parse("2024-05-01T00:00:00Z"),
                Instant.parse("2024-05-01T04:00:00Z"),
                Instant.parse("2024-05-01T08:00:00Z"),
                Instant.parse("2024-05-01T12:00:00Z")
            )
    }

    @Test
    fun generateShouldUseTwelveCandleStrideFromWindowSize48() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(
                            1L,
                            "BINANCE",
                            "SPOT",
                            "BTCUSDT"
                        )
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                candles(180)
            })

        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("1h"),
                mutableListOf<Int>(48, 72, 96, 120, 144),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-02-01T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.generatedWindowCount).isEqualTo(40L)
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .filteredOn(Predicate { row: ChartWindowFeatureRow -> row.windowSize == 48 })
            .extracting<Instant?, RuntimeException?>(ChartWindowFeatureRow::windowStartTime)
            .startsWith(
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-01-01T12:00:00Z")
            )
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .filteredOn(Predicate { row: ChartWindowFeatureRow -> row.windowSize == 144 }).hasSize(4)
    }

    @Test
    fun generateShouldLimitShortIntervalsToBtcAndEthSpotAndUsdMFutures() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
                        ChartWindowFeatureSymbol(2L, "BINANCE", "USD_M_FUTURES", "ETHUSDT"),
                        ChartWindowFeatureSymbol(3L, "BINANCE", "SPOT", "BNBUSDT"),
                        ChartWindowFeatureSymbol(4L, "BINANCE", "COIN_M_FUTURES", "BTCUSDT")
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                candles(Instant.parse("2024-01-01T00:00:00Z"), 12, 300L)
            })

        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("5m"),
                mutableListOf<Int>(12),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-02-01T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.selectedSymbolCount).isEqualTo(2)
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .extracting<String?, RuntimeException?>(ChartWindowFeatureRow::symbol)
            .containsExactlyInAnyOrder("BTCUSDT", "ETHUSDT")
    }

    @Test
    fun generateShouldRejectWindowContainingMissingCryptoCandle() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(
                            1L,
                            "BINANCE",
                            "SPOT",
                            "BTCUSDT"
                        )
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                val candles: MutableList<ChartWindowFeatureCandle> = ArrayList<ChartWindowFeatureCandle>(
                    candles(Instant.parse("2024-01-01T00:00:00Z"), 12, 300L)
                )
                candles.removeAt(6)
                candles.add(candle(Instant.parse("2024-01-01T01:00:00Z"), 300L, 12))
                candles
            })

        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("5m"),
                mutableListOf<Int>(12),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-02-01T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.generatedWindowCount).isZero()
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows()).isEmpty()
    }

    @Test
    fun generateShouldSkipMisalignedCandleWithoutFailingTheJob() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(
                            1L,
                            "BINANCE",
                            "SPOT",
                            "BTCUSDT"
                        )
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                val candles: MutableList<ChartWindowFeatureCandle> = ArrayList<ChartWindowFeatureCandle>(
                    candles(Instant.parse("2024-01-01T00:00:00Z"), 24, 300L)
                )
                candles.set(0, candle(Instant.parse("2024-01-01T00:00:01Z"), 300L, 0))
                candles
            })

        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("5m"),
                mutableListOf<Int>(12),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-02-01T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.generatedWindowCount).isPositive()
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .allMatch(Predicate { row: ChartWindowFeatureRow -> row.windowStartTime != Instant.parse("2024-01-01T00:00:01Z") })
    }

    @Test
    fun generateShouldRejectAContinuouslyShiftedSubsecondCandleGrid() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(
                            1L,
                            "BINANCE",
                            "SPOT",
                            "BTCUSDT"
                        )
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                candles(Instant.parse("2024-01-01T00:00:00.001Z"), 24, 300L)
            })

        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        val result = service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("5m"),
                mutableListOf<Int>(12),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-02-01T00:00:00Z")
            )
        )

        Assertions.assertThat(result!!.generatedWindowCount).isZero()
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows()).isEmpty()
        Assertions.assertThat<Replacement?>(writer.replacements()).hasSize(1)
    }

    @Test
    fun generateShouldSplitLongRequestsIntoUtcMonthsWithoutDuplicatingBoundaryOwnership() {
        val jdbcTemplate: NamedParameterJdbcTemplate =
            Mockito.mock<NamedParameterJdbcTemplate>(NamedParameterJdbcTemplate::class.java)
        val candleQueryCount = AtomicInteger()
        org.mockito.kotlin.whenever(
            jdbcTemplate.query<Any>(
                ArgumentMatchers.anyString(), org.mockito.kotlin.any<MutableMap<String, Any?>>(), org.mockito.kotlin.any<RowMapper<Any>>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val sql = invocation.getArgument<String?>(0, String::class.java)
                if (sql.contains("from market_symbol")) {
                    return@Answer java.util.List.of<ChartWindowFeatureSymbol>(
                        ChartWindowFeatureSymbol(
                            1L,
                            "BINANCE",
                            "SPOT",
                            "BTCUSDT"
                        )
                    )
                }
                if (sql.contains("limit 1")) {
                    return@Answer java.util.List.of<Instant>(Instant.parse("2024-01-01T00:00:00Z"))
                }
                candleQueryCount.incrementAndGet()
                val parameters: MutableMap<String, Any?> =
                    invocation.getArgument<MutableMap<String, Any?>>(1)
                val readEndTime = (parameters.get("endTime") as Timestamp).toInstant()
                candles(readEndTime.minusSeconds(24L * 60L * 60L), 24)
            })

        val writer = CapturingWriter()
        val service = ChartWindowFeatureGenerationService(
            jdbcTemplate,
            ChartWindowFeatureCalculator(),
            writer, ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter(writer), 8)
        )

        service.generate(
            ChartWindowFeatureGenerationRequest(
                mutableListOf<MarketType>(),
                mutableListOf<String>(),
                mutableListOf<String>(),
                mutableListOf<String>("1h"),
                mutableListOf<Int>(12),
                1,
                "chart-window-v1",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-03-01T00:00:00Z")
            )
        )

        Assertions.assertThat(candleQueryCount).hasValue(2)
        Assertions.assertThat<Replacement?>(writer.replacements())
            .extracting(Replacement::startTime, Replacement::endTime)
            .containsExactly(
                Tuple.tuple(
                    Instant.parse("2024-01-01T00:00:00Z"),
                    Instant.parse("2024-02-01T00:00:00Z")
                ),
                Tuple.tuple(
                    Instant.parse("2024-02-01T00:00:00Z"),
                    Instant.parse("2024-03-01T00:00:00Z")
                )
            )
        Assertions.assertThat<Replacement?>(writer.replacements())
            .extracting<Boolean?, RuntimeException?>(Replacement::includeLeadingOverlap)
            .containsExactly(true, false)
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .extracting<Instant?, RuntimeException?>(ChartWindowFeatureRow::windowStartTime)
            .doesNotHaveDuplicates()
            .contains(Instant.parse("2024-01-31T16:00:00Z"))
        Assertions.assertThat<ChartWindowFeatureRow?>(writer.rows())
            .filteredOn(Predicate { row: ChartWindowFeatureRow -> row.windowStartTime == Instant.parse("2024-01-31T16:00:00Z") })
            .allMatch(Predicate { row: ChartWindowFeatureRow -> row.windowEndTime!!.isAfter(Instant.parse("2024-02-01T00:00:00Z")) })
    }

    private class CapturingWriter : ChartWindowFeatureWriter(Mockito.mock(JdbcTemplate::class.java)) {
        private val rows: MutableList<ChartWindowFeatureRow> = ArrayList<ChartWindowFeatureRow>()
        private val replacements: MutableList<Replacement> = ArrayList<Replacement>()

        override fun replaceAll(
            windowSize: Int,
            marketSymbolId: Long,
            interval: String?,
            featureVersion: String?,
            targetRange: ChartWindowFeatureTargetRange,
            rows: MutableList<ChartWindowFeatureRow>
        ): Int {
            replacements.add(
                Replacement(
                    targetRange.startTime,
                    targetRange.endTime,
                    targetRange.includeLeadingOverlap
                )
            )
            this.rows.addAll(rows)
            return rows.size
        }

        override fun inspectRange(
            windowSize: Int,
            marketSymbolId: Long,
            interval: String?,
            featureVersion: String?,
            targetRange: ChartWindowFeatureTargetRange,
            expectedRows: MutableList<ChartWindowFeatureKey>?
        ): RangeState { return RangeState(false, false) }

        fun rows(): MutableList<ChartWindowFeatureRow> { return rows }

        fun replacements(): MutableList<Replacement> { return replacements }
    }

    private class BlockingWriter : ChartWindowFeatureWriter(Mockito.mock(JdbcTemplate::class.java)) {
        private val active = AtomicInteger()
        private val maxActive = AtomicInteger()
        private val entered = CountDownLatch(2)

        override fun replaceAll(
            windowSize: Int,
            marketSymbolId: Long,
            interval: String?,
            featureVersion: String?,
            targetRange: ChartWindowFeatureTargetRange,
            rows: MutableList<ChartWindowFeatureRow>
        ): Int {
            val currentActive = active.incrementAndGet()
            maxActive.accumulateAndGet(currentActive, IntBinaryOperator { a: Int, b: Int -> Math.max(a, b) })
            entered.countDown()
            try {
                entered.await(1, TimeUnit.SECONDS)
                return rows.size
            } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("Interrupted while waiting for parallel writer calls.", exception)
            } finally {
                active.decrementAndGet()
            }
        }

        fun maxActive(): Int { return maxActive.get() }

        override fun inspectRange(
            windowSize: Int,
            marketSymbolId: Long,
            interval: String?,
            featureVersion: String?,
            targetRange: ChartWindowFeatureTargetRange,
            expectedRows: MutableList<ChartWindowFeatureKey>?
        ): RangeState { return RangeState(false, false) }
    }

    private class CompleteWriter : ChartWindowFeatureWriter(Mockito.mock(JdbcTemplate::class.java)) {
        private val upsertCallCount = AtomicInteger()

        override fun replaceAll(
            windowSize: Int,
            marketSymbolId: Long,
            interval: String?,
            featureVersion: String?,
            targetRange: ChartWindowFeatureTargetRange,
            rows: MutableList<ChartWindowFeatureRow>
        ): Int {
            upsertCallCount.incrementAndGet()
            return rows.size
        }

        override fun inspectRange(
            windowSize: Int,
            marketSymbolId: Long,
            interval: String?,
            featureVersion: String?,
            targetRange: ChartWindowFeatureTargetRange,
            expectedRows: MutableList<ChartWindowFeatureKey>?
        ): RangeState { return RangeState(true, false) }

        fun upsertCallCount(): Int { return upsertCallCount.get() }
    }

    @kotlin.jvm.JvmRecord
    private data class Replacement(
        val startTime: Instant?,
        val endTime: Instant?,
        val includeLeadingOverlap: Boolean
    )

    companion object {
        private fun candles(count: Int): MutableList<ChartWindowFeatureCandle> {
            return candles(Instant.parse("2024-01-01T00:00:00Z"), count)
        }

        private fun candles(
            start: Instant,
            count: Int,
            intervalSeconds: Long = 3600L
        ): MutableList<ChartWindowFeatureCandle> {
            return IntStream.range(0, count)
                .mapToObj<ChartWindowFeatureCandle?>(IntFunction { index: Int ->
                    candle(
                        start.plusSeconds(index * intervalSeconds),
                        intervalSeconds,
                        index
                    )
                })
                .toList()
        }

        private fun candle(openTime: Instant, intervalSeconds: Long, index: Int): ChartWindowFeatureCandle {
            val open = BigDecimal.valueOf((100 + index).toLong())
            val close = BigDecimal.valueOf((101 + index).toLong())
            return ChartWindowFeatureCandle(
                openTime,
                openTime.plusSeconds(intervalSeconds - 1),
                open,
                close.add(BigDecimal.ONE),
                open.subtract(BigDecimal.ONE),
                close,
                BigDecimal.valueOf((1000 + index).toLong())
            )
        }
    }
}
