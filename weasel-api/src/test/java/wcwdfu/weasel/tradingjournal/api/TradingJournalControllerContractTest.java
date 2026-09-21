package wcwdfu.weasel.tradingjournal.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalSyncService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Tag("medium")
class TradingJournalControllerContractTest {

    @Test
    void episodeListUsesDocumentedJsonFieldNames() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.episodes(anyLong(), any(), any(), any(), any(), any(), any(), any())).thenReturn(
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
            .andExpect(jsonPath("$.items[0].positionSide").value("BOTH"))
            .andExpect(jsonPath("$.items[0].averageEntryPrice").value(60100.25))
            .andExpect(jsonPath("$.items[0].averageExitPrice").value(60500.75))
            .andExpect(jsonPath("$.items[0].fillCount").value(4))
            .andExpect(jsonPath("$.items[0].netPnl").value(11.84))
            .andExpect(jsonPath("$.items[0].commissionByAsset.USDT").value("0.42"))
            .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    void ledgerUsesExplicitFuturesWalletTransferType() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalQueryService query = mock(TradingJournalQueryService.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        when(query.ledger(anyLong(), any(), any(), any(), any(), any())).thenReturn(
            new TradingJournalResponses.LedgerList(List.of(new TradingJournalResponses.LedgerEvent(
                81, 99123, "FUTURES_WALLET_TRANSFER", "TRANSFER", "USDT", null,
                new BigDecimal("500"), 1_789_691_402_123L, Instant.parse("2026-09-18T03:10:02.123Z")
            )), null, false)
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
            .andExpect(jsonPath("$.items[0].amount").value(500));
    }

    @Test
    void episodeListRejectsRangeLongerThanThreeYearsWithPublicErrorContract() throws Exception {
        UserAccountService users = mock(UserAccountService.class);
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        UserAccount user = mock(UserAccount.class);
        when(user.getId()).thenReturn(7L);
        when(users.getByGoogleSubOrThrow(any())).thenReturn(user);
        TradingJournalQueryService query = new TradingJournalQueryService(
            repository, new tools.jackson.databind.ObjectMapper()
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
            .andExpect(jsonPath("$.code").value("TRADING_INVALID_REQUEST"))
            .andExpect(jsonPath("$.message").value("range must not exceed 3 years."));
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
