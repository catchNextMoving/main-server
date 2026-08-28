package wcwdfu.weasel.admin.batch.service;

import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pageRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pagination;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.admin.batch.api.request.AdminManualDailyBatchRequest;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestSummary;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Service
public class AdminManualDailyBatchService {

    public static final List<MarketType> DEFAULT_MARKETS = List.of(MarketType.SPOT, MarketType.USD_M_FUTURES);
    public static final List<String> DEFAULT_SOURCE_INTERVALS = List.of("5m", "1h", "1d");
    private static final Set<String> ALLOWED_SOURCE_INTERVALS = Set.copyOf(DEFAULT_SOURCE_INTERVALS);
    private static final List<String> QUOTE_ASSETS = List.of("USDT");

    private final DailyMarketDataManualRequestRepository requestRepository;
    private final ManualBatchLauncher launcher;
    private final Clock clock;

    public AdminManualDailyBatchService(
        DailyMarketDataManualRequestRepository requestRepository,
        ManualBatchLauncher launcher,
        Clock clock
    ) {
        this.requestRepository = requestRepository;
        this.launcher = launcher;
        this.clock = clock;
    }

    public ManualBatchRequestSummary create(AdminManualDailyBatchRequest input, UserAccount actor) {
        ResolvedRequest resolved = resolve(input);
        DailyMarketDataManualRequest request = requestRepository.saveAndFlush(new DailyMarketDataManualRequest(
            resolved.targetDay(),
            resolved.marketTypes().stream().map(Enum::name).toList(),
            resolved.symbolSelectionMode(),
            resolved.symbols(),
            resolved.sourceIntervals(),
            QUOTE_ASSETS,
            actor.getId(),
            actor.getEmail(),
            resolved.reason(),
            Instant.now(clock)
        ));
        ManualBatchLauncher.LaunchResult launchResult;
        request.markLaunchRequested(Instant.now(clock));
        requestRepository.saveAndFlush(request);
        try {
            launchResult = launcher.launch(request.getId());
            if (!launchResult.started()) {
                request.markQueued();
                requestRepository.saveAndFlush(request);
            }
        } catch (RuntimeException failure) {
            request.markLaunchFailed(failure.getMessage(), Instant.now(clock));
            requestRepository.saveAndFlush(request);
            launchResult = new ManualBatchLauncher.LaunchResult(false, launcher.mode(), failure.getMessage());
        }
        return summary(request, launchResult.mode(), launchResult.message());
    }

    public ManualBatchRequestSummary get(Long requestId) {
        return summary(require(requestId), null, null);
    }

    public ManualBatchRequestPage list(int page, int size) {
        var result = requestRepository.findAllByOrderByCreatedAtDescIdDesc(pageRequest(page, size));
        return new ManualBatchRequestPage(
            result.getContent().stream().map(request -> summary(request, null, null)).toList(),
            pagination(result, page, size)
        );
    }

    private ResolvedRequest resolve(AdminManualDailyBatchRequest input) {
        if (input == null || input.targetDay() == null) {
            throw badRequest("MANUAL_BATCH_TARGET_DAY_REQUIRED", "UTC 대상일이 필요합니다.");
        }
        LocalDate currentUtcDay = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (!input.targetDay().isBefore(currentUtcDay)) {
            throw badRequest("MANUAL_BATCH_TARGET_DAY_INVALID", "UTC 대상일은 오늘보다 이전이어야 합니다.");
        }
        List<MarketType> markets = input.marketTypes() == null || input.marketTypes().isEmpty()
            ? DEFAULT_MARKETS
            : input.marketTypes().stream().distinct().toList();
        if (markets.contains(MarketType.COIN_M_FUTURES)) {
            throw badRequest("MANUAL_BATCH_MARKET_UNSUPPORTED", "COIN_M_FUTURES는 아직 지원하지 않습니다.");
        }
        List<String> intervals = input.sourceIntervals() == null || input.sourceIntervals().isEmpty()
            ? DEFAULT_SOURCE_INTERVALS
            : input.sourceIntervals().stream().map(String::trim).distinct().toList();
        if (!ALLOWED_SOURCE_INTERVALS.containsAll(intervals)) {
            throw badRequest("MANUAL_BATCH_INTERVAL_UNSUPPORTED", "기준봉은 5m, 1h, 1d만 선택할 수 있습니다.");
        }
        intervals = intervals.stream().sorted(Comparator.comparingInt(DEFAULT_SOURCE_INTERVALS::indexOf)).toList();
        DailyMarketDataManualSymbolSelectionMode symbolSelectionMode = input.symbolSelectionMode() == null
            ? DailyMarketDataManualSymbolSelectionMode.EXPLICIT
            : input.symbolSelectionMode();
        List<String> symbols = input.symbols() == null ? List.of() : input.symbols().stream()
            .map(symbol -> symbol == null ? "" : symbol.trim().toUpperCase(Locale.ROOT))
            .filter(symbol -> !symbol.isBlank())
            .distinct()
            .sorted()
            .toList();
        if (symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.EXPLICIT && symbols.isEmpty()) {
            throw badRequest("MANUAL_BATCH_SYMBOL_REQUIRED", "수동 실행할 심볼을 하나 이상 선택해야 합니다.");
        }
        if (symbolSelectionMode == DailyMarketDataManualSymbolSelectionMode.ALL && !symbols.isEmpty()) {
            throw badRequest("MANUAL_BATCH_SYMBOL_SCOPE_CONFLICT", "전체 심볼 실행에서는 개별 심볼을 함께 지정할 수 없습니다.");
        }
        if (symbols.stream().anyMatch(symbol -> !symbol.matches("[A-Z0-9]{2,40}"))) {
            throw badRequest("MANUAL_BATCH_SYMBOL_INVALID", "심볼 형식이 올바르지 않습니다.");
        }
        String reason = input.reason() == null || input.reason().isBlank() ? null : input.reason().trim();
        if (reason != null && reason.length() > 500) {
            throw badRequest("MANUAL_BATCH_REASON_TOO_LONG", "실행 사유는 500자 이하여야 합니다.");
        }
        return new ResolvedRequest(input.targetDay(), markets, intervals, symbolSelectionMode, symbols, reason);
    }

    private DailyMarketDataManualRequest require(Long requestId) {
        return requestRepository.findById(requestId).orElseThrow(() -> new AdminBatchApiException(
            HttpStatus.NOT_FOUND,
            "MANUAL_BATCH_REQUEST_NOT_FOUND",
            "수동 배치 요청을 찾을 수 없습니다."
        ));
    }

    private ManualBatchRequestSummary summary(
        DailyMarketDataManualRequest request,
        String launchMode,
        String launchMessage
    ) {
        return new ManualBatchRequestSummary(
            request.getId(),
            request.getPeriodType().name(),
            request.getTargetDay(),
            request.getMarketTypes(),
            request.getSymbolSelectionMode().name(),
            request.getSymbols(),
            request.getSourceIntervals(),
            derivedIntervals(request.getSourceIntervals()),
            request.getQuoteAssets(),
            request.getStatus().name(),
            request.getRequestedByEmail(),
            request.getRequestReason(),
            request.getLaunchErrorMessage(),
            launchMode,
            launchMessage,
            request.getCreatedAt(),
            request.getLaunchRequestedAt(),
            request.getStartedAt(),
            request.getCompletedAt()
        );
    }

    private List<String> derivedIntervals(List<String> sources) {
        return DEFAULT_SOURCE_INTERVALS.stream()
            .filter(sources::contains)
            .flatMap(source -> switch (source) {
                case "5m" -> List.of("5m", "15m", "30m").stream();
                case "1h" -> List.of("1h", "2h", "4h", "6h", "8h", "12h").stream();
                case "1d" -> List.of("1d", "3d", "1w").stream();
                default -> throw new IllegalStateException("Unsupported source interval: " + source);
            })
            .toList();
    }

    private AdminBatchApiException badRequest(String code, String message) {
        return new AdminBatchApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    private record ResolvedRequest(
        LocalDate targetDay,
        List<MarketType> marketTypes,
        List<String> sourceIntervals,
        DailyMarketDataManualSymbolSelectionMode symbolSelectionMode,
        List<String> symbols,
        String reason
    ) {
    }
}
