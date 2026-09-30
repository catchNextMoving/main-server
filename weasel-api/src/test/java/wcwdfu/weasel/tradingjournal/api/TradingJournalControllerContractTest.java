package wcwdfu.weasel.tradingjournal.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator;
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;
import wcwdfu.weasel.tradingjournal.service.TradingJournalSyncService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Tag("medium")
class TradingJournalControllerContractTest {

    @Test
    void rateLimitedAdmissionReturnsRetryTimeInsteadOfPermissionError() throws Exception {
        var users = mock(UserAccountService.class);
        var user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        var sync = mock(TradingJournalSyncService.class);
        Instant retryAt = Instant.parse("2026-09-28T00:01:00Z");
        when(sync.connect(7L, "api-key", "api-secret")).thenThrow(
            new wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", retryAt));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TradingJournalController(
            users, mock(TradingJournalRepository.class), sync, mock(TradingJournalQueryService.class)
        )).setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver()).build();
        mvc.perform(post("/api/v1/trading-journal/connection")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"apiKey\":\"api-key\",\"apiSecret\":\"api-secret\"}"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("BINANCE_RATE_LIMIT_WAIT"))
            .andExpect(jsonPath("$.details.retryAt").value(retryAt.toString()))
            .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                .doesNotContain("api-key", "api-secret", "enabledPermissions"));
    }

    @Test
    void waitingSyncResponseContainsRetryAtAndPreservesSyncId() throws Exception {
        var users = mock(UserAccountService.class);
        var user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        var query = mock(TradingJournalQueryService.class);
        var syncId = java.util.UUID.randomUUID();
        Instant now = Instant.parse("2026-09-28T00:00:00Z");
        Instant retryAt = now.plusSeconds(60);
        when(query.job(7L, syncId)).thenReturn(new TradingJournalResponses.Sync(syncId,
            "INITIAL", "WAITING_RATE_LIMIT", now.minusSeconds(1000), now,
            5, 10, 0, 0, "BINANCE_RATE_LIMIT_WAIT", List.of(), 1, 2, List.of(), now, now, null, retryAt));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        )).setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver()).build();
        mvc.perform(get("/api/v1/trading-journal/sync/" + syncId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.syncId").value(syncId.toString()))
            .andExpect(jsonPath("$.status").value("WAITING_RATE_LIMIT"))
            .andExpect(jsonPath("$.retryAt").value(retryAt.toString()));
    }

    @Test
    void partialCompletionHasTerminalTimestampAndSeparateHistoryInConnectionResponse() throws Exception {
        var users = mock(UserAccountService.class);
        var user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        var query = mock(TradingJournalQueryService.class);
        var syncId = java.util.UUID.randomUUID();
        var historyId = java.util.UUID.randomUUID();
        Instant now = Instant.parse("2026-09-28T00:00:00Z");
        Instant retryAt = Instant.parse("2026-10-01T00:00:00Z");
        when(query.job(7L, syncId)).thenReturn(new TradingJournalResponses.Sync(syncId,
            "INITIAL", "PARTIALLY_COMPLETED", now.minusSeconds(1000), now,
            100, 200, 23, 16, null, List.of(), 52, 62, List.of(), now, now, now, retryAt));
        when(query.connection(7L)).thenReturn(new TradingJournalResponses.Connection(
            "BINANCE", "USD_M_FUTURES", "fingerprint", "ACTIVE", now, now, null, historyId,
            "PAID", new TradingJournalResponses.JournalLimits(6, 150_000, 300_000), syncId,
            new TradingJournalResponses.HistoryBackfill(historyId, "WAITING_QUOTA", 10, retryAt)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        )).setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver()).build();
        mvc.perform(get("/api/v1/trading-journal/sync/" + syncId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PARTIALLY_COMPLETED"))
            .andExpect(jsonPath("$.completedAt").value(now.toString()))
            .andExpect(jsonPath("$.retryAt").value(retryAt.toString()));
        mvc.perform(get("/api/v1/trading-journal/connection"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.activeSyncId").isEmpty())
            .andExpect(jsonPath("$.lastSyncId").value(syncId.toString()))
            .andExpect(jsonPath("$.historyBackfill.syncId").value(historyId.toString()))
            .andExpect(jsonPath("$.historyBackfill.remainingWindows").value(10))
            .andExpect(jsonPath("$.historyBackfill.retryAt").value(retryAt.toString()));
    }

    @Test
    void historyRetryBeforeMonthlyDeadlineReturnsConflictAndRetryAt() throws Exception {
        var users = mock(UserAccountService.class);
        var user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        var sync = mock(TradingJournalSyncService.class);
        Instant retryAt = Instant.parse("2026-10-01T00:00:00Z");
        when(sync.retryHistory(org.mockito.ArgumentMatchers.eq(7L), any())).thenThrow(new TradingJournalApiException(
            org.springframework.http.HttpStatus.CONFLICT, "TRADING_HISTORY_NOT_DUE", "History is not due.",
            Map.of("retryAt", retryAt.toString()), null));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TradingJournalController(
            users, mock(TradingJournalRepository.class), sync, mock(TradingJournalQueryService.class)
        )).setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver()).build();

        mvc.perform(post("/api/v1/trading-journal/sync/history"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("TRADING_HISTORY_NOT_DUE"))
            .andExpect(jsonPath("$.details.retryAt").value(retryAt.toString()));
    }

    @Test
    void unsafeApiKeyReturnsEnabledPermissionsWithoutCredentials() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        TradingJournalSyncService sync = mock(TradingJournalSyncService.class);
        when(sync.connect(7L, "api-key", "api-secret")).thenThrow(new TradingJournalApiException(
            org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "BINANCE_API_KEY_UNSAFE_PERMISSIONS",
            "Turn off trading and withdrawal permissions in Binance, then register or retry this API key.",
            Map.of("enabledPermissions", List.of("enableFutures", "enableWithdrawals")), null
        ));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TradingJournalController(
            users, mock(TradingJournalRepository.class), sync, mock(TradingJournalQueryService.class)
        )).setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver()).build();

        mvc.perform(post("/api/v1/trading-journal/connection")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"apiKey\":\"api-key\",\"apiSecret\":\"api-secret\"}"))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.code").value("BINANCE_API_KEY_UNSAFE_PERMISSIONS"))
            .andExpect(jsonPath("$.details.enabledPermissions[0]").value("enableFutures"))
            .andExpect(jsonPath("$.details.enabledPermissions[1]").value("enableWithdrawals"))
            .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                .doesNotContain("api-key", "api-secret"));
    }

    @Test
    void syncStartRejectsPermissionsChangedAfterConnection() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        TradingJournalSyncService sync = mock(TradingJournalSyncService.class);
        when(sync.start(org.mockito.ArgumentMatchers.eq(7L), any())).thenThrow(new TradingJournalApiException(
            org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "BINANCE_API_KEY_UNSAFE_PERMISSIONS",
            "Turn off trading, withdrawal, and transfer permissions in Binance, then retry the sync.",
            Map.of("enabledPermissions", List.of("enableSpotAndMarginTrading")), null
        ));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TradingJournalController(
            users, mock(TradingJournalRepository.class), sync, mock(TradingJournalQueryService.class)
        )).setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver()).build();

        mvc.perform(post("/api/v1/trading-journal/sync"))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.code").value("BINANCE_API_KEY_UNSAFE_PERMISSIONS"))
            .andExpect(jsonPath("$.details.enabledPermissions[0]").value("enableSpotAndMarginTrading"));
    }

    @Test
    void duplicateBinanceAccountReturnsConflictWithoutExposingTheOwnerOrCredentials() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        TradingJournalSyncService sync = mock(TradingJournalSyncService.class);
        doThrow(new TradingJournalApiException(
            org.springframework.http.HttpStatus.CONFLICT, "TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED",
            "This Binance account is already connected to another CatchNext account."
        )).when(sync).connect(7L, "api-key", "api-secret");
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), sync, mock(TradingJournalQueryService.class)
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(post("/api/v1/trading-journal/connection")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"apiKey\":\"api-key\",\"apiSecret\":\"api-secret\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED"))
            .andExpect(jsonPath("$.details").isEmpty())
            .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                .doesNotContain("api-key", "api-secret", "userAccountId", "SgsR"));
    }

    @Test
    void symbolSummaryUsesAuthenticatedAccountAndExposesGrossAndNetPnl() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.symbolSummary(7L)).thenReturn(new TradingJournalResponses.SymbolSummary(List.of(
            new TradingJournalResponses.SymbolProfitLoss(
                "BTCUSDT", "USDT", 3L, new BigDecimal("13"), new BigDecimal("4"),
                new BigDecimal("9"), 1L
            )
        )));
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/summary/symbols"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].symbol").value("BTCUSDT"))
            .andExpect(jsonPath("$.items[0].pnlAsset").value("USDT"))
            .andExpect(jsonPath("$.items[0].closedEpisodeCount").value(3))
            .andExpect(jsonPath("$.items[0].grossProfit").value(13))
            .andExpect(jsonPath("$.items[0].grossLoss").value(4))
            .andExpect(jsonPath("$.items[0].netPnl").value(9))
            .andExpect(jsonPath("$.items[0].incompleteFinancialEpisodeCount").value(1));
        verify(query).symbolSummary(7L);
    }

    @Test
    void episodeListUsesDocumentedJsonFieldNames() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.episodes(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
            org.mockito.ArgumentMatchers.anyBoolean()
        )).thenReturn(
            new TradingJournalResponses.EpisodeList(List.of(new TradingJournalResponses.Episode(
                10L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
                Instant.parse("2026-09-18T03:10:02.123Z"), Instant.parse("2026-09-18T05:24:41.991Z"),
                new BigDecimal("0.03"), new BigDecimal("0.03"), new BigDecimal("60100.25"),
                new BigDecimal("60500.75"), 4, new BigDecimal("12.34"),
                new BigDecimal("0.42"), new BigDecimal("-0.08"), new BigDecimal("11.84"),
                "USDT", Map.of("USDT", "0.42"), true, "ALLOCATED", "PROFIT", "memo"
            )), null, false)
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/episodes")
                .queryParam("from", "1756684800000")
                .queryParam("to", "1759276800000"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].symbol").value("BTCUSDT"))
            .andExpect(jsonPath("$.items[0].marketType").value("USD_M_FUTURES"))
            .andExpect(jsonPath("$.items[0].positionSide").value("BOTH"))
            .andExpect(jsonPath("$.items[0].direction").value("LONG"))
            .andExpect(jsonPath("$.items[0].status").value("CLOSED"))
            .andExpect(jsonPath("$.items[0].openedAt").value("2026-09-18T03:10:02.123Z"))
            .andExpect(jsonPath("$.items[0].closedAt").value("2026-09-18T05:24:41.991Z"))
            .andExpect(jsonPath("$.items[0].averageEntryPrice").value(60100.25))
            .andExpect(jsonPath("$.items[0].averageExitPrice").value(60500.75))
            .andExpect(jsonPath("$.items[0].fillCount").value(4))
            .andExpect(jsonPath("$.items[0].netPnl").value(11.84))
            .andExpect(jsonPath("$.items[0].pnlAsset").value("USDT"))
            .andExpect(jsonPath("$.items[0].outcome").value("PROFIT"))
            .andExpect(jsonPath("$.items[0].commissionByAsset.USDT").value("0.42"))
            .andExpect(jsonPath("$.items[0].entryNotional").value(1803.0075))
            .andExpect(jsonPath("$.items[0].leverage").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.items[0].entryInitialMargin").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.items[0].important").value(false))
            .andExpect(jsonPath("$.items[0].hidden").value(false))
            .andExpect(jsonPath("$.items[0].preview").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.hasMore").value(false));

        verify(query).episodes(
            7L, 1756684800000L, 1759276800000L, null, null, null, null,
            null, null, null, null, null, false
        );
    }

    @Test
    void calendarUsesDocumentedDayAndAssetFields() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.episodeCalendar(anyLong(), anyInt(), any(), any(), any(), any(), any(), any()))
            .thenReturn(new TradingJournalResponses.EpisodeCalendar(
                2026, "Asia/Seoul", List.of(new TradingJournalResponses.EpisodeCalendarDay(
                    LocalDate.of(2026, 7, 10), 1783609200000L, 1783695600000L,
                    2L, Map.of("USDT", new BigDecimal("-0.82"))
                ))
            ));
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/episodes/calendar")
                .queryParam("year", "2026"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.year").value(2026))
            .andExpect(jsonPath("$.days[0].date").value("2026-07-10"))
            .andExpect(jsonPath("$.days[0].episodeCount").value(2))
            .andExpect(jsonPath("$.days[0].netPnlByAsset.USDT").value(-0.82));
    }

    @Test
    void ledgerUsesExplicitFuturesWalletTransferType() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.ledger(anyLong(), any(), any(), any(), any(), any(), any(), any())).thenReturn(
            new TradingJournalResponses.LedgerList(List.of(
                new TradingJournalResponses.LedgerEvent(
                    81, 99123, "FUTURES_WALLET_TRANSFER", "TRANSFER", "USDT", null,
                    new BigDecimal("500"), 1_789_691_402_123L, Instant.parse("2026-09-18T03:10:02.123Z")
                ),
                new TradingJournalResponses.LedgerEvent(
                    80, 99122, "FUTURES_WALLET_TRANSFER", "TRANSFER", "USDT", null,
                    new BigDecimal("-300"), 1_789_691_401_123L, Instant.parse("2026-09-18T03:10:01.123Z")
                )
            ), null, false)
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/ledger")
                .queryParam("from", "1756684800000")
                .queryParam("to", "1759276800000")
                .queryParam("eventType", "FUTURES_WALLET_TRANSFER"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].eventType").value("FUTURES_WALLET_TRANSFER"))
            .andExpect(jsonPath("$.items[0].incomeType").value("TRANSFER"))
            .andExpect(jsonPath("$.items[0].amount").value(500))
            .andExpect(jsonPath("$.items[1].amount").value(-300))
            .andExpect(jsonPath("$.items[1].occurredAt").value("2026-09-18T03:10:01.123Z"));
    }

    @Test
    void episodeListRejectsRangeOutsidePolicyWithPublicLimitDetails() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        JournalPolicy paid = new JournalPolicy(JournalTier.PAID, 3, 50_000, 100_000);
        Instant cutoff = Instant.parse("2023-01-01T00:00:00Z");
        when(policyService.resolve(7L)).thenReturn(paid);
        when(policyService.cutoff(paid, Instant.parse("2026-01-01T00:00:00Z"))).thenReturn(cutoff);
        TradingJournalQueryService query = new TradingJournalQueryService(
            repository,
            new tools.jackson.databind.ObjectMapper(),
            new PositionEpisodeActionAggregator(),
            policyService,
            Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
        );
        TradingJournalController controller = new TradingJournalController(
            users, repository, mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();
        long from = Instant.parse("2023-01-01T00:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-01-01T00:00:00.001Z").toEpochMilli();

        mvc.perform(get("/api/v1/trading-journal/episodes")
                .queryParam("from", Long.toString(from))
                .queryParam("to", Long.toString(to)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("TRADING_JOURNAL_POLICY_RANGE_EXCEEDED"))
            .andExpect(jsonPath("$.details.journalTier").value("PAID"))
            .andExpect(jsonPath("$.details.historyYears").value(3))
            .andExpect(jsonPath("$.details.maxFills").value(50_000))
            .andExpect(jsonPath("$.details.maxLedgerEvents").value(100_000))
            .andExpect(jsonPath("$.details.earliestAllowedAt").value("2023-01-01T00:00:00Z"));
    }

    @Test
    void walletTransactionPageExcludesAddressesAndUsesNumberedPaginationContract() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.walletTransactions(7L, null, null, 1, 10, "DEPOSIT")).thenReturn(
            new TradingJournalResponses.WalletTransactionPage(
                List.of(new TradingJournalResponses.WalletTransaction(
                    1L, "DEPOSIT", "record-1", "USDT", new BigDecimal("100"), null,
                    "ETH", "1", "COMPLETED", "tx-1",
                    Instant.parse("2026-09-20T00:00:00Z"), Instant.parse("2026-09-20T00:01:00Z")
                )),
                1, 10, 1, 1, false, false
            )
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/wallet-transactions")
                .queryParam("page", "1")
                .queryParam("size", "10")
                .queryParam("direction", "DEPOSIT"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].direction").value("DEPOSIT"))
            .andExpect(jsonPath("$.items[0].recordId").value("record-1"))
            .andExpect(jsonPath("$.items[0].amount").value(100))
            .andExpect(jsonPath("$.items[0].statusNormalized").value("COMPLETED"))
            .andExpect(jsonPath("$.items[0].address").doesNotExist())
            .andExpect(jsonPath("$.items[0].addressTag").doesNotExist())
            .andExpect(jsonPath("$.page").value(1))
            .andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void episodePageUsesNumberedPaginationJsonContract() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.episodes(
            7L, null, null, null, null, 2, 10, null, null, null, null, null, false
        )).thenReturn(
            new TradingJournalResponses.EpisodePage(List.of(), 2, 10, 15, 2, true, false)
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/episodes")
                .queryParam("page", "2")
                .queryParam("size", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isArray())
            .andExpect(jsonPath("$.page").value(2))
            .andExpect(jsonPath("$.size").value(10))
            .andExpect(jsonPath("$.totalItems").value(15))
            .andExpect(jsonPath("$.totalPages").value(2))
            .andExpect(jsonPath("$.hasPrevious").value(true))
            .andExpect(jsonPath("$.hasNext").value(false))
            .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void episodePagePassesPairedCalendarDayRangeToQueryService() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        long from = Instant.parse("2026-11-01T04:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-11-02T05:00:00Z").toEpochMilli();
        when(query.episodes(
            7L, from, to, null, null, 1, 10, null, null, null, null, null, false
        )).thenReturn(
            new TradingJournalResponses.EpisodePage(List.of(), 1, 10, 0, 0, false, false)
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/episodes")
                .queryParam("page", "1")
                .queryParam("size", "10")
                .queryParam("from", Long.toString(from))
                .queryParam("to", Long.toString(to)))
            .andExpect(status().isOk());

        verify(query).episodes(
            7L, from, to, null, null, 1, 10, null, null, null, null, null, false
        );
    }

    @Test
    void ledgerPageUsesNumberedPaginationJsonContract() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.ledger(7L, null, null, null, null, 1, 10, "FUNDING_FEE")).thenReturn(
            new TradingJournalResponses.LedgerPage(List.of(), 1, 10, 0, 0, false, false)
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/ledger")
                .queryParam("page", "1")
                .queryParam("size", "10")
                .queryParam("eventType", "FUNDING_FEE"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isEmpty())
            .andExpect(jsonPath("$.page").value(1))
            .andExpect(jsonPath("$.size").value(10))
            .andExpect(jsonPath("$.totalItems").value(0))
            .andExpect(jsonPath("$.totalPages").value(0))
            .andExpect(jsonPath("$.hasPrevious").value(false))
            .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void episodeDetailExposesAdditivePresentationActionContract() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        var episode = new TradingJournalResponses.Episode(
            4102L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2026-09-18T03:10:02.123Z"), Instant.parse("2026-09-18T05:24:41.991Z"),
            new BigDecimal("0.5"), new BigDecimal("0.5"), new BigDecimal("60000"),
            new BigDecimal("60123.45"), 10, new BigDecimal("42.10"), new BigDecimal("0.28"),
            BigDecimal.ZERO, new BigDecimal("41.82"), "USDT", Map.of("USDT", "0.28"),
            true, "ALLOCATED", "PROFIT", ""
        );
        var marker = new TradingJournalResponses.FillMarker(1_789_691_402_999L, new BigDecimal("60123.45"));
        var action = new TradingJournalResponses.PresentationAction(
            "4102:10-19", 3, "FINAL_EXIT", 881L, 10, new BigDecimal("0.5"),
            new BigDecimal("60123.45"), new BigDecimal("42.10"), new BigDecimal("0.28"),
            1_789_691_402_100L, 1_789_691_402_999L, BigDecimal.ZERO, true, 19,
            Map.of("5m", new TradingJournalResponses.Chart(
                "5m", marker, List.of(), 0, null, TradingJournalResponses.ChartContinuationStatus.NONE
            ))
        );
        when(query.detail(7L, 4102L, true)).thenReturn(
            new TradingJournalResponses.EpisodeDetail(episode, List.of(), List.of(action))
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/episodes/4102"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.events").isArray())
            .andExpect(jsonPath("$.actions[0].id").value("4102:10-19"))
            .andExpect(jsonPath("$.actions[0].type").value("FINAL_EXIT"))
            .andExpect(jsonPath("$.actions[0].orderId").value(881))
            .andExpect(jsonPath("$.actions[0].fillCount").value(10))
            .andExpect(jsonPath("$.actions[0].totalAllocatedQuantity").value(0.5))
            .andExpect(jsonPath("$.actions[0].weightedAveragePrice").value(60123.45))
            .andExpect(jsonPath("$.actions[0].summedAllocatedRealizedPnl").value(42.10))
            .andExpect(jsonPath("$.actions[0].summedAllocatedCommission").value(0.28))
            .andExpect(jsonPath("$.actions[0].aggregated").value(true))
            .andExpect(jsonPath("$.actions[0].representativeEventSequence").value(19))
            .andExpect(jsonPath("$.actions[0].charts.5m.marker.executedAtEpochMs")
                .value(1_789_691_402_999L))
            .andExpect(jsonPath("$.actions[0].charts.5m.marker.price").value(60123.45))
            .andExpect(jsonPath("$.actions[0].charts.5m.continuationStartIndex").value(0))
            .andExpect(jsonPath("$.actions[0].charts.5m.finalExitMarker").doesNotExist())
            .andExpect(jsonPath("$.actions[0].charts.5m.continuationStatus").value("NONE"));

        mvc.perform(get("/api/v1/trading-journal/episodes/4102").param("includeEventCharts", "false"))
            .andExpect(status().isOk());
        verify(query).detail(7L, 4102L, false);
    }

    @Test
    void episodeStatePatchReturnsFlagsAndImportantUsage() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.updateEpisodeState(7L, 4102L, true, true)).thenReturn(
            new TradingJournalResponses.EpisodeState(
                4102L, true, true, new TradingJournalResponses.ImportantUsage(17, null, true)
            )
        );
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(patch("/api/v1/trading-journal/episodes/4102")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{\"important\":true,\"hidden\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.episodeId").value(4102))
            .andExpect(jsonPath("$.important").value(true))
            .andExpect(jsonPath("$.hidden").value(true))
            .andExpect(jsonPath("$.importantUsage.current").value(17))
            .andExpect(jsonPath("$.importantUsage.limit").doesNotExist())
            .andExpect(jsonPath("$.importantUsage.unlimited").value(true));
    }

    @Test
    void hiddenCountsExposeRequestedGroupingTimeZone() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.hiddenEpisodeCounts(
            7L, null, null, "BTCUSDT", null, null, true, "Asia/Seoul"
        )).thenReturn(new TradingJournalResponses.HiddenEpisodeCounts(
            "Asia/Seoul",
            List.of(new TradingJournalResponses.HiddenEpisodeCount(java.time.LocalDate.of(2026, 9, 21), 3))
        ));
        TradingJournalController controller = new TradingJournalController(
            users, mock(TradingJournalRepository.class), mock(TradingJournalSyncService.class), query
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new OAuth2PrincipalResolver())
            .build();

        mvc.perform(get("/api/v1/trading-journal/episodes/hidden-counts")
                .queryParam("symbol", "BTCUSDT")
                .queryParam("important", "true")
                .queryParam("groupTimeZone", "Asia/Seoul"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.groupTimeZone").value("Asia/Seoul"))
            .andExpect(jsonPath("$.counts[0].date").value("2026-09-21"))
            .andExpect(jsonPath("$.counts[0].count").value(3));
    }

    private static final class OAuth2PrincipalResolver
        implements org.springframework.web.method.support.HandlerMethodArgumentResolver {

        @Override
        public boolean supportsParameter(org.springframework.core.MethodParameter parameter) {
            return parameter.hasParameterAnnotation(
                org.springframework.security.core.annotation.AuthenticationPrincipal.class
            );
        }

        @Override
        public Object resolveArgument(
            org.springframework.core.MethodParameter parameter,
            org.springframework.web.method.support.ModelAndViewContainer container,
            org.springframework.web.context.request.NativeWebRequest request,
            org.springframework.web.bind.support.WebDataBinderFactory binderFactory
        ) {
            OAuth2User principal = mock(OAuth2User.class);
            when(principal.getAttribute("sub")).thenReturn("google-sub");
            return principal;
        }
    }
}
