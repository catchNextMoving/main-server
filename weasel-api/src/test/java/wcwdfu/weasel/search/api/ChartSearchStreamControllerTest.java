package wcwdfu.weasel.search.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.AsyncEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.chat.api.ChatApiExceptionHandler;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.service.ChartSearchQueryService;
import wcwdfu.weasel.search.service.ChartSearchRedisEventPublisher;
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry;
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease;
import wcwdfu.weasel.search.service.ChartSearchStreamService;
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.search.service.ChartSearchThreadSnapshot;

@Tag("medium")
class ChartSearchStreamControllerTest {

    private final ChartSearchQueryService queries = mock(ChartSearchQueryService.class);
    private final ChartSearchStreamConnectionRegistry registry = mock(ChartSearchStreamConnectionRegistry.class);
    private final ChartSearchStreamService streams = new ChartSearchStreamService(
        queries, mock(ChartSearchRedisEventPublisher.class), registry, new SimpleMeterRegistry(), 1800000, 3000
    );
    private final Lease lease = new Lease(1L, UUID.randomUUID(), UUID.randomUUID());
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var principal = new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("sub", "sub"), "sub"
        );
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities())
        );
        when(queries.threadOwnerId("sub", 10L)).thenReturn(1L);
        when(queries.threadSnapshot("sub", 10L)).thenReturn(new ChartSearchThreadSnapshot(1L, List.of()));
        when(registry.acquire(1L, null)).thenReturn(lease);
        when(registry.renew(any())).thenReturn(true);
        mvc = MockMvcBuilders.standaloneSetup(new ChartSearchController(
                queries,
                streams,
                mock(UserAccountService.class),
                mock(SearchEngineAvailabilityService.class)
            ))
            .setControllerAdvice(new ChatApiExceptionHandler())
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .build();
    }

    @AfterEach
    void tearDown() {
        streams.closeForShutdown();
        SecurityContextHolder.clearContext();
    }

    @Test
    void forwardsLastEventIdAndReturnsSnapshotWithTheSameReconnectIdentity() throws Exception {
        when(registry.acquire(1L, lease.eventId())).thenReturn(lease);

        var result = mvc.perform(get("/api/v1/chart-search/stream")
                .param("threadId", "10").header("Last-Event-ID", lease.eventId())
                .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(status().isOk()).andExpect(request().asyncStarted())
            .andExpect(header().string("X-Accel-Buffering", "no")).andReturn();

        assertThat(result.getResponse().getContentAsString())
            .contains("id:" + lease.eventId(), "event:connected", "event:snapshot");
        verify(registry).acquire(1L, lease.eventId());
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    void returnsJsonAndRetryAfterEvenWhenTheClientAcceptsOnlySse(int statusCode) throws Exception {
        String code = statusCode == 429 ? "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED" : "SSE_CONNECTION_REGISTRY_UNAVAILABLE";
        when(registry.acquire(1L, null)).thenThrow(new ChatApiException(
            HttpStatus.valueOf(statusCode), code, "Unavailable", Map.of("retryAfterSeconds", 3L)
        ));

        mvc.perform(get("/api/v1/chart-search/stream").param("threadId", "10").accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(status().is(statusCode)).andExpect(header().string("Retry-After", "3"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.code").value(code))
            .andExpect(jsonPath("$.details.retryAfterSeconds").value(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"completion", "timeout", "error"})
    void servletLifecycleCallbacksReleaseTheSlotExactlyOnce(String callback) throws Exception {
        var result = mvc.perform(get("/api/v1/chart-search/stream").param("threadId", "10"))
            .andExpect(request().asyncStarted()).andReturn();
        var context = (MockAsyncContext) result.getRequest().getAsyncContext();
        var event = new AsyncEvent(context, result.getRequest(), result.getResponse(), new IOException("Disconnected"));
        for (var listener : List.copyOf(context.getListeners())) {
            switch (callback) {
                case "completion" -> listener.onComplete(event);
                case "timeout" -> listener.onTimeout(event);
                case "error" -> listener.onError(event);
                default -> throw new IllegalArgumentException(callback);
            }
        }

        streams.closeForShutdown();
        verify(registry, times(1)).release(lease);
    }
}
