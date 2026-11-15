package wcwdfu.weasel.tradingjournal.api

import org.assertj.core.api.Assertions
import org.hamcrest.Matchers
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.core.MethodParameter
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.ResultMatcher
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.*
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService
import wcwdfu.weasel.tradingjournal.service.TradingJournalSyncService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.*

@Tag("medium")
class TradingJournalControllerContractTest {
    @Test
    fun syncStartAndSummarySerializeStoredCountsAndNumericStatistics() {
        val users = Mockito.mock(UserAccountService::class.java)
        val user = Mockito.mock(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val query = Mockito.mock(TradingJournalQueryService::class.java)
        val sync = Mockito.mock(TradingJournalSyncService::class.java)
        val syncId = UUID.randomUUID()
        val now = Instant.parse("2026-01-01T00:00:00Z")
        org.mockito.kotlin.whenever(sync.start(org.mockito.kotlin.eq(7L), org.mockito.kotlin.any())).thenReturn(syncId)
        org.mockito.kotlin.whenever(sync.retryHistory(org.mockito.kotlin.eq(7L), org.mockito.kotlin.any())).thenReturn(syncId)
        org.mockito.kotlin.whenever(query.job(7L, syncId)).thenReturn(Sync(syncId, "INCREMENTAL", "QUEUED", now, now,
            0, 0, 0, 0, null, mutableListOf(), 0, 0, mutableListOf(), now, null, null, null, 1200, 2300))
        val total = TradePerformance(3, 1, 1, 1, BigDecimal("33.33"), 1)
        val empty = TradePerformance(0, 0, 0, 0, null, 0)
        org.mockito.kotlin.whenever(query.summary(7L, null, null)).thenReturn(Summary(now, now, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, mutableListOf(),
            TradeStatistics(total, total, empty)))
        val mvc = MockMvcBuilders.standaloneSetup(TradingJournalController(users,
            Mockito.mock(TradingJournalRepository::class.java), sync, query))
            .setControllerAdvice(TradingJournalApiExceptionHandler()).setCustomArgumentResolvers(OAuth2PrincipalResolver()).build()
        for (endpoint in listOf("/sync", "/sync/history")) {
            mvc.perform(MockMvcRequestBuilders.post("/api/v1/trading-journal$endpoint"))
                .andExpect(MockMvcResultMatchers.status().isAccepted())
                .andExpect(MockMvcResultMatchers.jsonPath("$.storedFills").value(1200))
                .andExpect(MockMvcResultMatchers.jsonPath("$.storedFinancialEvents").value(2300))
                .andExpect(MockMvcResultMatchers.jsonPath("$.importedFills").value(0))
        }
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/trading-journal/summary"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.tradeStatistics.total.tradeCount").value(3))
            .andExpect(MockMvcResultMatchers.jsonPath("$.tradeStatistics.total.winRate").value(33.33))
            .andExpect(MockMvcResultMatchers.jsonPath("$.tradeStatistics.shortTrades.winRate").value(Matchers.nullValue()))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rateLimitedAdmissionReturnsRetryTimeInsteadOfPermissionError() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val sync: TradingJournalSyncService =
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java)
        val retryAt = Instant.parse("2026-09-28T00:01:00Z")
        org.mockito.kotlin.whenever(sync.connect(7L, "api-key", "api-secret")).thenThrow(
            BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", retryAt)
        )
        val mvc = MockMvcBuilders.standaloneSetup(
            TradingJournalController(
                users,
                Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
                sync,
                Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
            )
        ).setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver()).build()
        mvc.perform(
            MockMvcRequestBuilders.post("/api/v1/trading-journal/connection")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"apiKey\":\"api-key\",\"apiSecret\":\"api-secret\"}")
        )
            .andExpect(MockMvcResultMatchers.status().isServiceUnavailable())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("BINANCE_RATE_LIMIT_WAIT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.retryAt").value(retryAt.toString()))
            .andExpect(ResultMatcher { result: MvcResult ->
                Assertions.assertThat(result.getResponse().getContentAsString())
                    .doesNotContain("api-key", "api-secret", "enabledPermissions")
            })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun waitingSyncResponseContainsRetryAtAndPreservesSyncId() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val syncId = UUID.randomUUID()
        val now = Instant.parse("2026-09-28T00:00:00Z")
        val retryAt = now.plusSeconds(60)
        org.mockito.kotlin.whenever(query.job(7L, syncId)).thenReturn(
            TradingJournalResponses.Sync(
                syncId,
                "INITIAL",
                "WAITING_RATE_LIMIT",
                now.minusSeconds(1000),
                now,
                5,
                10,
                0,
                0,
                "BINANCE_RATE_LIMIT_WAIT",
                mutableListOf<String>(),
                1,
                2,
                mutableListOf<SyncWindow>(),
                now,
                now,
                null,
                retryAt, 1234L, 5678L
            )
        )
        val mvc = MockMvcBuilders.standaloneSetup(
            TradingJournalController(
                users,
                Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
                Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
                query
            )
        ).setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver()).build()
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/trading-journal/sync/" + syncId))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.syncId").value(syncId.toString()))
            .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("WAITING_RATE_LIMIT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.retryAt").value(retryAt.toString()))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun partialCompletionHasTerminalTimestampAndSeparateHistoryInConnectionResponse() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val syncId = UUID.randomUUID()
        val historyId = UUID.randomUUID()
        val now = Instant.parse("2026-09-28T00:00:00Z")
        val retryAt = Instant.parse("2026-10-01T00:00:00Z")
        org.mockito.kotlin.whenever(query.job(7L, syncId)).thenReturn(
            TradingJournalResponses.Sync(
                syncId,
                "INITIAL",
                "PARTIALLY_COMPLETED",
                now.minusSeconds(1000),
                now,
                100,
                200,
                23,
                16,
                null,
                mutableListOf<String>(),
                52,
                62,
                mutableListOf<SyncWindow>(),
                now,
                now,
                now,
                retryAt, 1234L, 5678L
            )
        )
        org.mockito.kotlin.whenever(query.connection(7L)).thenReturn(
            TradingJournalResponses.Connection(
                "BINANCE", "USD_M_FUTURES", "fingerprint", "ACTIVE", now, now, null, historyId,
                "PAID", JournalLimits(6, 150000, 300000), syncId,
                HistoryBackfill(historyId, "WAITING_QUOTA", 10, retryAt), 1234L, 5678L
            )
        )
        val mvc = MockMvcBuilders.standaloneSetup(
            TradingJournalController(
                users,
                Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
                Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
                query
            )
        ).setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver()).build()
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/trading-journal/sync/" + syncId))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("PARTIALLY_COMPLETED"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.storedFills").value(1234))
            .andExpect(MockMvcResultMatchers.jsonPath("$.storedFinancialEvents").value(5678))
            .andExpect(MockMvcResultMatchers.jsonPath("$.completedAt").value(now.toString()))
            .andExpect(MockMvcResultMatchers.jsonPath("$.retryAt").value(retryAt.toString()))
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/trading-journal/connection"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.storedFills").value(1234))
            .andExpect(MockMvcResultMatchers.jsonPath("$.storedFinancialEvents").value(5678))
            .andExpect(MockMvcResultMatchers.jsonPath("$.activeSyncId").isEmpty())
            .andExpect(MockMvcResultMatchers.jsonPath("$.lastSyncId").value(syncId.toString()))
            .andExpect(MockMvcResultMatchers.jsonPath("$.historyBackfill.syncId").value(historyId.toString()))
            .andExpect(MockMvcResultMatchers.jsonPath("$.historyBackfill.remainingWindows").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.historyBackfill.retryAt").value(retryAt.toString()))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun historyRetryBeforeMonthlyDeadlineReturnsConflictAndRetryAt() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val sync: TradingJournalSyncService =
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java)
        val retryAt = Instant.parse("2026-10-01T00:00:00Z")
        org.mockito.kotlin.whenever(sync.retryHistory(org.mockito.kotlin.eq(7L), org.mockito.kotlin.anyOrNull<Instant>())).thenThrow(
            TradingJournalApiException(
                HttpStatus.CONFLICT, "TRADING_HISTORY_NOT_DUE", "History is not due.",
                java.util.Map.of<String, Any?>("retryAt", retryAt.toString()), null
            )
        )
        val mvc = MockMvcBuilders.standaloneSetup(
            TradingJournalController(
                users,
                Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
                sync,
                Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
            )
        ).setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver()).build()

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/trading-journal/sync/history"))
            .andExpect(MockMvcResultMatchers.status().isConflict())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("TRADING_HISTORY_NOT_DUE"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.retryAt").value(retryAt.toString()))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun unsafeApiKeyReturnsEnabledPermissionsWithoutCredentials() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val sync: TradingJournalSyncService =
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java)
        org.mockito.kotlin.whenever(sync.connect(7L, "api-key", "api-secret")).thenThrow(
            TradingJournalApiException(
                HttpStatus.UNPROCESSABLE_ENTITY, "BINANCE_API_KEY_UNSAFE_PERMISSIONS",
                "Turn off trading and withdrawal permissions in Binance, then register or retry this API key.",
                java.util.Map.of<String, Any?>(
                    "enabledPermissions",
                    mutableListOf<String>("enableFutures", "enableWithdrawals")
                ), null
            )
        )
        val mvc = MockMvcBuilders.standaloneSetup(
            TradingJournalController(
                users,
                Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
                sync,
                Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
            )
        ).setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver()).build()

        mvc.perform(
            MockMvcRequestBuilders.post("/api/v1/trading-journal/connection")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"apiKey\":\"api-key\",\"apiSecret\":\"api-secret\"}")
        )
            .andExpect(MockMvcResultMatchers.status().isUnprocessableEntity())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("BINANCE_API_KEY_UNSAFE_PERMISSIONS"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.enabledPermissions[0]").value("enableFutures"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.enabledPermissions[1]").value("enableWithdrawals"))
            .andExpect(ResultMatcher { result: MvcResult ->
                Assertions.assertThat(result.getResponse().getContentAsString())
                    .doesNotContain("api-key", "api-secret")
            })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun syncStartRejectsPermissionsChangedAfterConnection() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val sync: TradingJournalSyncService =
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java)
        org.mockito.kotlin.whenever(sync.start(org.mockito.kotlin.eq(7L), org.mockito.kotlin.anyOrNull<Instant>())).thenThrow(
            TradingJournalApiException(
                HttpStatus.UNPROCESSABLE_ENTITY, "BINANCE_API_KEY_UNSAFE_PERMISSIONS",
                "Turn off trading, withdrawal, and transfer permissions in Binance, then retry the sync.",
                java.util.Map.of<String, Any?>("enabledPermissions", mutableListOf<String>("enableSpotAndMarginTrading")), null
            )
        )
        val mvc = MockMvcBuilders.standaloneSetup(
            TradingJournalController(
                users,
                Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
                sync,
                Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
            )
        ).setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver()).build()

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/trading-journal/sync"))
            .andExpect(MockMvcResultMatchers.status().isUnprocessableEntity())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("BINANCE_API_KEY_UNSAFE_PERMISSIONS"))
            .andExpect(
                MockMvcResultMatchers.jsonPath("$.details.enabledPermissions[0]").value("enableSpotAndMarginTrading")
            )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun duplicateBinanceAccountReturnsConflictWithoutExposingTheOwnerOrCredentials() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val sync: TradingJournalSyncService? =
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java)
        Mockito.doThrow(
            TradingJournalApiException(
                HttpStatus.CONFLICT, "TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED",
                "This Binance account is already connected to another CatchNext account."
            )
        ).`when`<TradingJournalSyncService?>(sync).connect(7L, "api-key", "api-secret")
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            sync!!,
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.post("/api/v1/trading-journal/connection")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"apiKey\":\"api-key\",\"apiSecret\":\"api-secret\"}")
        )
            .andExpect(MockMvcResultMatchers.status().isConflict())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details").isEmpty())
            .andExpect(ResultMatcher { result: MvcResult ->
                Assertions.assertThat(result.getResponse().getContentAsString())
                    .doesNotContain("api-key", "api-secret", "userAccountId", "SgsR")
            })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun symbolSummaryUsesAuthenticatedAccountAndExposesGrossAndNetPnl() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(query.symbolSummary(7L)).thenReturn(
            SymbolSummary(
                java.util.List.of<SymbolProfitLoss>(
                    SymbolProfitLoss(
                        "BTCUSDT", "USDT", 3L, BigDecimal("13"), BigDecimal("4"),
                        BigDecimal("9"), 1L
                    )
                )
            )
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/trading-journal/summary/symbols"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].symbol").value("BTCUSDT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].pnlAsset").value("USDT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].closedEpisodeCount").value(3))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].grossProfit").value(13))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].grossLoss").value(4))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].netPnl").value(9))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].incompleteFinancialEpisodeCount").value(1))
        Mockito.verify<TradingJournalQueryService>(query).symbolSummary(7L)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun episodeListUsesDocumentedJsonFieldNames() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(
            query.episodes(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Int>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Int>(),
                org.mockito.kotlin.anyOrNull<Int>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                ArgumentMatchers.anyBoolean()
            )
        ).thenReturn(
            EpisodeList(
                java.util.List.of<Episode>(
                    Episode(
                        10L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
                        Instant.parse("2026-09-18T03:10:02.123Z"), Instant.parse("2026-09-18T05:24:41.991Z"),
                        BigDecimal("0.03"), BigDecimal("0.03"), BigDecimal("60100.25"),
                        BigDecimal("60500.75"), 4, BigDecimal("12.34"),
                        BigDecimal("0.42"), BigDecimal("-0.08"), BigDecimal("11.84"),
                        "USDT", java.util.Map.of<String, String>("USDT", "0.42"), true, "ALLOCATED", "PROFIT", "memo"
                    )
                ), null, false
            )
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes")
                .queryParam("from", "1756684800000")
                .queryParam("to", "1759276800000")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].symbol").value("BTCUSDT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].marketType").value("USD_M_FUTURES"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].positionSide").value("BOTH"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].direction").value("LONG"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].status").value("CLOSED"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].openedAt").value("2026-09-18T03:10:02.123Z"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].closedAt").value("2026-09-18T05:24:41.991Z"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].averageEntryPrice").value(60100.25))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].averageExitPrice").value(60500.75))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].fillCount").value(4))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].netPnl").value(11.84))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].pnlAsset").value("USDT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].outcome").value("PROFIT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].commissionByAsset.USDT").value("0.42"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].entryNotional").value(1803.0075))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].leverage").value<Any>(Matchers.nullValue()))
            .andExpect(
                MockMvcResultMatchers.jsonPath("$.items[0].entryInitialMargin").value<Any>(Matchers.nullValue())
            )
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].important").value(false))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].hidden").value(false))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].preview").value<Any>(Matchers.nullValue()))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hasMore").value(false))

        Mockito.verify<TradingJournalQueryService>(query).episodes(
            7L, 1756684800000L, 1759276800000L, null, null, null, null,
            null, null, null, null, null, false
        )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun calendarUsesDocumentedDayAndAssetFields() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(
            query.episodeCalendar(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyInt(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        )
            .thenReturn(
                EpisodeCalendar(
                    2026, "Asia/Seoul", java.util.List.of<EpisodeCalendarDay>(
                        EpisodeCalendarDay(
                            LocalDate.of(2026, 7, 10), 1783609200000L, 1783695600000L,
                            2L, java.util.Map.of<String, BigDecimal>("USDT", BigDecimal("-0.82"))
                        )
                    )
                )
            )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes/calendar")
                .queryParam("year", "2026")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.year").value(2026))
            .andExpect(MockMvcResultMatchers.jsonPath("$.days[0].date").value("2026-07-10"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.days[0].episodeCount").value(2))
            .andExpect(MockMvcResultMatchers.jsonPath("$.days[0].netPnlByAsset.USDT").value(-0.82))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun ledgerUsesExplicitFuturesWalletTransferType() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(
            query.ledger(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Int>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Int>(),
                org.mockito.kotlin.anyOrNull<Int>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        ).thenReturn(
            LedgerList(
                java.util.List.of<LedgerEvent>(
                    LedgerEvent(
                        81, 99123, "FUTURES_WALLET_TRANSFER", "TRANSFER", "USDT", null,
                        BigDecimal("500"), 1789691402123L, Instant.parse("2026-09-18T03:10:02.123Z")
                    ),
                    LedgerEvent(
                        80, 99122, "FUTURES_WALLET_TRANSFER", "TRANSFER", "USDT", null,
                        BigDecimal("-300"), 1789691401123L, Instant.parse("2026-09-18T03:10:01.123Z")
                    )
                ), null, false
            )
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/ledger")
                .queryParam("from", "1756684800000")
                .queryParam("to", "1759276800000")
                .queryParam("eventType", "FUTURES_WALLET_TRANSFER")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].eventType").value("FUTURES_WALLET_TRANSFER"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].incomeType").value("TRANSFER"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].amount").value(500))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[1].amount").value(-300))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[1].occurredAt").value("2026-09-18T03:10:01.123Z"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun episodeListRejectsRangeOutsidePolicyWithPublicLimitDetails() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val repository: TradingJournalRepository? =
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val policyService: TradingJournalPolicyService =
            Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
        val paid = JournalPolicy(JournalTier.PAID, 3, 50000, 100000)
        val cutoff = Instant.parse("2023-01-01T00:00:00Z")
        org.mockito.kotlin.whenever(policyService.resolve(7L)).thenReturn(paid)
        org.mockito.kotlin.whenever(policyService.cutoff(paid, Instant.parse("2026-01-01T00:00:00Z"))).thenReturn(cutoff)
        val query = TradingJournalQueryService(
            repository!!,
            ObjectMapper(),
            PositionEpisodeActionAggregator(),
            policyService,
            Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
        )
        val controller = TradingJournalController(
            users, repository, Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java), query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(TradingJournalApiExceptionHandler())
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()
        val from = Instant.parse("2023-01-01T00:00:00Z").toEpochMilli()
        val to = Instant.parse("2026-01-01T00:00:00.001Z").toEpochMilli()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes")
                .queryParam("from", from.toString())
                .queryParam("to", to.toString())
        )
            .andExpect(MockMvcResultMatchers.status().isBadRequest())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("TRADING_JOURNAL_POLICY_RANGE_EXCEEDED"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.journalTier").value("PAID"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.historyYears").value(3))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.maxFills").value(50000))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.maxLedgerEvents").value(100000))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.earliestAllowedAt").value("2023-01-01T00:00:00Z"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun walletTransactionPageExcludesAddressesAndUsesNumberedPaginationContract() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(query.walletTransactions(7L, null, null, 1, 10, "DEPOSIT")).thenReturn(
            WalletTransactionPage(
                java.util.List.of<WalletTransaction>(
                    WalletTransaction(
                        1L, "DEPOSIT", "record-1", "USDT", BigDecimal("100"), null,
                        "ETH", "1", "COMPLETED", "tx-1",
                        Instant.parse("2026-09-20T00:00:00Z"), Instant.parse("2026-09-20T00:01:00Z")
                    )
                ),
                1, 10, 1, 1, false, false
            )
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/wallet-transactions")
                .queryParam("page", "1")
                .queryParam("size", "10")
                .queryParam("direction", "DEPOSIT")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].direction").value("DEPOSIT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].recordId").value("record-1"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].amount").value(100))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].statusNormalized").value("COMPLETED"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].address").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].addressTag").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.page").value(1))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalItems").value(1))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun episodePageUsesNumberedPaginationJsonContract() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(
            query.episodes(
                7L, null, null, null, null, 2, 10, null, null, null, null, null, false
            )
        ).thenReturn(
            EpisodePage(mutableListOf<Episode>(), 2, 10, 15, 2, true, false)
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes")
                .queryParam("page", "2")
                .queryParam("size", "10")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items").isArray())
            .andExpect(MockMvcResultMatchers.jsonPath("$.page").value(2))
            .andExpect(MockMvcResultMatchers.jsonPath("$.size").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalItems").value(15))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalPages").value(2))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hasPrevious").value(true))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hasNext").value(false))
            .andExpect(MockMvcResultMatchers.jsonPath("$.nextCursor").doesNotExist())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun episodePagePassesPairedCalendarDayRangeToQueryService() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val from = Instant.parse("2026-11-01T04:00:00Z").toEpochMilli()
        val to = Instant.parse("2026-11-02T05:00:00Z").toEpochMilli()
        org.mockito.kotlin.whenever(
            query.episodes(
                7L, from, to, null, null, 1, 10, null, null, null, null, null, false
            )
        ).thenReturn(
            EpisodePage(mutableListOf<Episode>(), 1, 10, 0, 0, false, false)
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes")
                .queryParam("page", "1")
                .queryParam("size", "10")
                .queryParam("from", from.toString())
                .queryParam("to", to.toString())
        )
            .andExpect(MockMvcResultMatchers.status().isOk())

        Mockito.verify<TradingJournalQueryService>(query).episodes(
            7L, from, to, null, null, 1, 10, null, null, null, null, null, false
        )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun ledgerPageUsesNumberedPaginationJsonContract() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(query.ledger(7L, null, null, null, null, 1, 10, "FUNDING_FEE")).thenReturn(
            LedgerPage(mutableListOf<LedgerEvent>(), 1, 10, 0, 0, false, false)
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/ledger")
                .queryParam("page", "1")
                .queryParam("size", "10")
                .queryParam("eventType", "FUNDING_FEE")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items").isEmpty())
            .andExpect(MockMvcResultMatchers.jsonPath("$.page").value(1))
            .andExpect(MockMvcResultMatchers.jsonPath("$.size").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalItems").value(0))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalPages").value(0))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hasPrevious").value(false))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hasNext").value(false))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun episodeDetailExposesAdditivePresentationActionContract() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        val episode = Episode(
            4102L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2026-09-18T03:10:02.123Z"), Instant.parse("2026-09-18T05:24:41.991Z"),
            BigDecimal("0.5"), BigDecimal("0.5"), BigDecimal("60000"),
            BigDecimal("60123.45"), 10, BigDecimal("42.10"), BigDecimal("0.28"),
            BigDecimal.ZERO, BigDecimal("41.82"), "USDT", java.util.Map.of<String, String>("USDT", "0.28"),
            true, "ALLOCATED", "PROFIT", ""
        )
        val marker = FillMarker(1789691402999L, BigDecimal("60123.45"))
        val action = PresentationAction(
            "4102:10-19", 3, "FINAL_EXIT", 881L, 10, BigDecimal("0.5"),
            BigDecimal("60123.45"), BigDecimal("42.10"), BigDecimal("0.28"),
            1789691402100L, 1789691402999L, BigDecimal.ZERO, true, 19,
            java.util.Map.of<String, Chart>(
                "5m", Chart(
                    "5m",
                    marker,
                    mutableListOf<Candle>(),
                    0,
                    null,
                    TradingJournalResponses.ChartContinuationStatus.NONE
                )
            )
        )
        org.mockito.kotlin.whenever(query.detail(7L, 4102L, true)).thenReturn(
            EpisodeDetail(
                episode,
                mutableListOf<TradingJournalResponses.Event>(),
                java.util.List.of<PresentationAction>(action)
            )
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes/4102"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.events").isArray())
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].id").value("4102:10-19"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].type").value("FINAL_EXIT"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].orderId").value(881))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].fillCount").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].totalAllocatedQuantity").value(0.5))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].weightedAveragePrice").value(60123.45))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].summedAllocatedRealizedPnl").value(42.10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].summedAllocatedCommission").value(0.28))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].aggregated").value(true))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].representativeEventSequence").value(19))
            .andExpect(
                MockMvcResultMatchers.jsonPath("$.actions[0].charts.5m.marker.executedAtEpochMs")
                    .value(1789691402999L)
            )
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].charts.5m.marker.price").value(60123.45))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].charts.5m.continuationStartIndex").value(0))
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].charts.5m.finalExitMarker").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.actions[0].charts.5m.continuationStatus").value("NONE"))

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes/4102").param("includeEventCharts", "false")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
        Mockito.verify<TradingJournalQueryService>(query).detail(7L, 4102L, false)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun episodeStatePatchReturnsFlagsAndImportantUsage() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(query.updateEpisodeState(7L, 4102L, true, true)).thenReturn(
            EpisodeState(
                4102L, true, true, ImportantUsage(17, null, true)
            )
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.patch("/api/v1/trading-journal/episodes/4102")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"important\":true,\"hidden\":true}")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.episodeId").value(4102))
            .andExpect(MockMvcResultMatchers.jsonPath("$.important").value(true))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hidden").value(true))
            .andExpect(MockMvcResultMatchers.jsonPath("$.importantUsage.current").value(17))
            .andExpect(MockMvcResultMatchers.jsonPath("$.importantUsage.limit").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.importantUsage.unlimited").value(true))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun hiddenCountsExposeRequestedGroupingTimeZone() {
        val users: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val query: TradingJournalQueryService =
            Mockito.mock<TradingJournalQueryService>(TradingJournalQueryService::class.java)
        val user: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(user.id).thenReturn(7L)
        org.mockito.kotlin.whenever(users.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(user)
        org.mockito.kotlin.whenever(
            query.hiddenEpisodeCounts(
                7L, null, null, "BTCUSDT", null, null, true, "Asia/Seoul"
            )
        ).thenReturn(
            HiddenEpisodeCounts(
                "Asia/Seoul",
                java.util.List.of<HiddenEpisodeCount>(HiddenEpisodeCount(LocalDate.of(2026, 9, 21), 3))
            )
        )
        val controller = TradingJournalController(
            users,
            Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java),
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java),
            query
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(OAuth2PrincipalResolver())
            .build()

        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes/hidden-counts")
                .queryParam("symbol", "BTCUSDT")
                .queryParam("important", "true")
                .queryParam("groupTimeZone", "Asia/Seoul")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.groupTimeZone").value("Asia/Seoul"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.counts[0].date").value("2026-09-21"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.counts[0].count").value(3))
    }

    private class OAuth2PrincipalResolver

        : HandlerMethodArgumentResolver {
        override fun supportsParameter(parameter: MethodParameter): Boolean {
            return parameter.hasParameterAnnotation<AuthenticationPrincipal>(
                AuthenticationPrincipal::class.java
            )
        }

        override fun resolveArgument(
            parameter: MethodParameter,
            container: ModelAndViewContainer?,
            request: NativeWebRequest,
            binderFactory: WebDataBinderFactory?
        ): Any {
            val principal: OAuth2User = Mockito.mock<OAuth2User>(OAuth2User::class.java)
            org.mockito.kotlin.whenever(principal.getAttribute<Any>("sub")).thenReturn("google-sub")
            return principal
        }
    }
}
