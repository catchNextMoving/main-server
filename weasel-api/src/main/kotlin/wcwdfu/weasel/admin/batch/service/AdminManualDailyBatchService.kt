package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

import org.springframework.data.domain.Page
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import wcwdfu.weasel.admin.batch.api.request.AdminManualDailyBatchRequest
import wcwdfu.weasel.admin.batch.api.request.AdminManualMonthlyRecoveryRequest
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestSummary
import wcwdfu.weasel.admin.batch.service.ManualBatchLauncher.LaunchResult
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.*
import java.time.format.DateTimeParseException
import java.util.function.Supplier
import java.util.function.ToIntFunction

@Service
class AdminManualDailyBatchService(
    private val requestRepository: DailyMarketDataManualRequestRepository,
    private val launcher: ManualBatchLauncher,
    private val clock: Clock
) {
    fun create(input: AdminManualDailyBatchRequest?, actor: UserAccount): ManualBatchRequestSummary {
        if (input == null || input.targetDay == null) {
            throw badRequest("MANUAL_BATCH_TARGET_DAY_REQUIRED", "UTC 대상일이 필요합니다.")
        }
        val currentUtcDay = LocalDate.now(clock.withZone(ZoneOffset.UTC))
        if (!input.targetDay.isBefore(currentUtcDay)) {
            throw badRequest("MANUAL_BATCH_TARGET_DAY_INVALID", "UTC 대상일은 오늘보다 이전이어야 합니다.")
        }
        val resolved = resolveScope(
            input.marketTypes, input.sourceIntervals, input.symbolSelectionMode, input.symbols, input.reason
        )
        return persistAndLaunch(
            DailyMarketDataManualRequest(
                input.targetDay,
                resolved.marketTypes!!.stream().map<String> { obj: MarketType -> obj.name }.toList(),
                resolved.symbolSelectionMode,
                resolved.symbols!!,
                resolved.sourceIntervals!!,
                QUOTE_ASSETS,
                actor.id,
                actor.email,
                resolved.reason,
                Instant.now(clock)
            )
        )
    }

    fun createMonthly(input: AdminManualMonthlyRecoveryRequest?, actor: UserAccount): ManualBatchRequestSummary {
        if (input == null || input.targetMonth == null || input.targetMonth.isJavaBlank()) {
            throw badRequest("MANUAL_BATCH_TARGET_MONTH_REQUIRED", "UTC 대상 월이 필요합니다.")
        }
        if (!input.targetMonth.matches("[0-9]{4}-[0-9]{2}".toRegex())) {
            throw badRequest("MANUAL_BATCH_TARGET_MONTH_INVALID", "대상 월은 yyyy-MM 형식이어야 합니다.")
        }
        val targetMonth: YearMonth
        try { targetMonth = YearMonth.parse(input.targetMonth) } catch (exception: DateTimeParseException) {
            throw badRequest("MANUAL_BATCH_TARGET_MONTH_INVALID", "대상 월은 yyyy-MM 형식이어야 합니다.")
        }
        if (targetMonth.getYear() < 1 || !targetMonth.isBefore(YearMonth.now(clock.withZone(ZoneOffset.UTC)))) {
            throw badRequest("MANUAL_BATCH_TARGET_MONTH_INVALID", "대상 월은 현재 UTC 월보다 이전이어야 합니다.")
        }
        val resolved = resolveScope(
            input.marketTypes, DEFAULT_SOURCE_INTERVALS, input.symbolSelectionMode, input.symbols, input.reason
        )
        return persistAndLaunch(
            DailyMarketDataManualRequest.monthly(
                targetMonth,
                resolved.marketTypes!!.stream().map<String> { obj: MarketType -> obj.name }.toList(),
                resolved.symbolSelectionMode,
                resolved.symbols!!,
                actor.id,
                actor.email,
                resolved.reason,
                Instant.now(clock)
            )
        )
    }

    private fun persistAndLaunch(newRequest: DailyMarketDataManualRequest): ManualBatchRequestSummary {
        val request: DailyMarketDataManualRequest =
            requestRepository.saveAndFlush<DailyMarketDataManualRequest>(newRequest)
        var launchResult: LaunchResult
        request.markLaunchRequested(Instant.now(clock))
        requestRepository.saveAndFlush<DailyMarketDataManualRequest>(request)
        try {
            launchResult = launcher.launch(request.id!!)
            if (!launchResult.started) {
                request.markQueued()
                requestRepository.saveAndFlush<DailyMarketDataManualRequest>(request)
            }
        } catch (failure: RuntimeException) {
            request.markLaunchFailed(failure.message, Instant.now(clock))
            requestRepository.saveAndFlush<DailyMarketDataManualRequest>(request)
            launchResult = LaunchResult(false, launcher.mode(), failure.message)
        }
        return summary(request, launchResult.mode, launchResult.message)
    }

    fun get(requestId: Long): ManualBatchRequestSummary { return summary(require(requestId), null, null) }

    fun list(page: Int, size: Int): ManualBatchRequestPage {
        val result: Page<DailyMarketDataManualRequest> =
            requestRepository.findAllByOrderByCreatedAtDescIdDesc(AdminBatchQuerySupport.pageRequest(page, size))
        return ManualBatchRequestPage(
            result.getContent().stream().map<ManualBatchRequestSummary> { request: DailyMarketDataManualRequest ->
                summary(
                    request,
                    null,
                    null
                )
            }.toList(),
            AdminBatchQuerySupport.pagination(result, page, size)
        )
    }

    private fun resolveScope(
        marketTypes: MutableList<MarketType>?,
        sourceIntervals: MutableList<String>?,
        requestedMode: DailyMarketDataManualSymbolSelectionMode?,
        requestedSymbols: MutableList<String>?,
        requestedReason: String?
    ): ResolvedScope {
        val markets = if (marketTypes == null || marketTypes.isEmpty())
            DEFAULT_MARKETS
        else
            marketTypes.stream().distinct().toList()
        if (markets.stream().anyMatch { value: MarketType? -> value == null }) {
            throw badRequest("MANUAL_BATCH_MARKET_UNSUPPORTED", "시장 값이 필요합니다.")
        }
        if (markets.contains(MarketType.COIN_M_FUTURES)) {
            throw badRequest("MANUAL_BATCH_MARKET_UNSUPPORTED", "COIN_M_FUTURES는 아직 지원하지 않습니다.")
        }
        if (sourceIntervals != null && sourceIntervals.stream().anyMatch { value: String? -> value == null }) {
            throw badRequest("MANUAL_BATCH_INTERVAL_UNSUPPORTED", "기준봉 값이 필요합니다.")
        }
        var intervals = if (sourceIntervals == null || sourceIntervals.isEmpty())
            DEFAULT_SOURCE_INTERVALS
        else
            sourceIntervals.stream().map<String> { obj: String -> obj.trim { it <= ' ' } }.distinct().toList()
        if (!ALLOWED_SOURCE_INTERVALS.containsAll(intervals)) {
            throw badRequest("MANUAL_BATCH_INTERVAL_UNSUPPORTED", "기준봉은 5m, 1h, 1d만 선택할 수 있습니다.")
        }
        intervals = intervals.stream()
            .sorted(Comparator.comparingInt<String?>(ToIntFunction { o: String -> DEFAULT_SOURCE_INTERVALS.indexOf(o) }))
            .toList()
        val symbolSelectionMode = if (requestedMode == null)
            DailyMarketDataManualSymbolSelectionMode.EXPLICIT
        else
            requestedMode
        val symbols = if (requestedSymbols == null) mutableListOf<String>() else requestedSymbols.stream()
            .map<String> { symbol: String? -> if (symbol == null) "" else symbol.trim { it <= ' ' }.uppercase() }
            .filter { symbol: String -> !symbol.isJavaBlank() }
            .distinct()
            .sorted()
            .toList()
        if (symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.EXPLICIT && symbols.isEmpty()) {
            throw badRequest("MANUAL_BATCH_SYMBOL_REQUIRED", "수동 실행할 심볼을 하나 이상 선택해야 합니다.")
        }
        if (symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.ALL && !symbols.isEmpty()) {
            throw badRequest("MANUAL_BATCH_SYMBOL_SCOPE_CONFLICT", "전체 심볼 실행에서는 개별 심볼을 함께 지정할 수 없습니다.")
        }
        if (symbols.stream()
                .anyMatch { symbol: String -> symbol == "ALL" || !symbol.matches("[A-Z0-9]{2,40}".toRegex()) }
        ) { throw badRequest("MANUAL_BATCH_SYMBOL_INVALID", "심볼 형식이 올바르지 않습니다.") }
        val reason: String? =
            if (requestedReason == null || requestedReason.isJavaBlank()) null else requestedReason.trim { it <= ' ' }
        if (reason != null && reason.length > 500) {
            throw badRequest("MANUAL_BATCH_REASON_TOO_LONG", "실행 사유는 500자 이하여야 합니다.")
        }
        return ResolvedScope(markets, intervals, symbolSelectionMode, symbols, reason)
    }

    private fun require(requestId: Long): DailyMarketDataManualRequest {
        return requestRepository.findById(requestId).orElseThrow<AdminBatchApiException>(Supplier {
            AdminBatchApiException(
                HttpStatus.NOT_FOUND,
                "MANUAL_BATCH_REQUEST_NOT_FOUND",
                "수동 배치 요청을 찾을 수 없습니다."
            )
        })
    }

    private fun summary(
        request: DailyMarketDataManualRequest,
        launchMode: String?,
        launchMessage: String?
    ): ManualBatchRequestSummary {
        return ManualBatchRequestSummary(
            request.id,
            request.periodType!!.name,
            request.targetDay,
            if (request.targetMonth == null) null else YearMonth.from(request.targetMonth).toString(),
            request.getMarketTypes(),
            request.symbolSelectionMode.name,
            request.getSymbols(),
            request.getSourceIntervals(),
            derivedIntervals(request.getSourceIntervals()),
            request.getQuoteAssets(),
            request.status!!.name,
            request.requestedByEmail,
            request.requestReason,
            request.launchErrorMessage,
            launchMode,
            launchMessage,
            request.createdAt,
            request.launchRequestedAt,
            request.startedAt,
            request.completedAt
        )
    }

    private fun derivedIntervals(sources: MutableList<String>): MutableList<String> {
        return DEFAULT_SOURCE_INTERVALS.stream()
            .filter { o: String -> sources.contains(o) }
            .flatMap<String?> { source: String ->
                when (source) {
                    "5m" -> mutableListOf<String>("5m", "15m", "30m").stream()
                    "1h" -> mutableListOf<String>("1h", "2h", "4h", "6h", "8h", "12h").stream()
                    "1d" -> mutableListOf<String>("1d", "3d", "1w").stream()
                    else -> throw IllegalStateException("Unsupported source interval: " + source)
                }
            }
            .toList()
    }

    private fun badRequest(code: String?, message: String?): AdminBatchApiException {
        return AdminBatchApiException(HttpStatus.BAD_REQUEST, code, message)
    }

    @kotlin.jvm.JvmRecord
    private data class ResolvedScope(
        val marketTypes: MutableList<MarketType>?,
        val sourceIntervals: MutableList<String>?,
        val symbolSelectionMode: DailyMarketDataManualSymbolSelectionMode?,
        val symbols: MutableList<String>?,
        val reason: String?
    )

    companion object {
        val DEFAULT_MARKETS: MutableList<MarketType> = java.util.List.of<MarketType>(MarketType.SPOT, MarketType.USD_M_FUTURES)
        val DEFAULT_SOURCE_INTERVALS: MutableList<String> = mutableListOf<String>("5m", "1h", "1d")
        private val ALLOWED_SOURCE_INTERVALS: MutableSet<String> = java.util.Set.copyOf<String>(DEFAULT_SOURCE_INTERVALS)
        private val QUOTE_ASSETS: MutableList<String> = mutableListOf<String>("USDT")
    }
}
