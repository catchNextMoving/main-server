package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.config.GuestSearchProperties;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import wcwdfu.weasel.search.infra.SearchEngineRequestException;
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;
import wcwdfu.weasel.user.account.domain.AccountTier;

class GuestChartSearchServiceTest {
    private final GuestSearchAdmissionPolicy admission = mock(GuestSearchAdmissionPolicy.class);
    private final SearchEngineClient engine = mock(SearchEngineClient.class);
    private final SearchEngineAvailabilityService availability = mock(SearchEngineAvailabilityService.class);
    private final GuestSearchProperties properties = new GuestSearchProperties(10, 10, 3600, 2, 120,
        "test", "", false, 8388608, 16000000);
    private final GuestChartSearchService service = new GuestChartSearchService(admission, properties, engine, availability);
    private final GuestSearchIdentity.Identity identity = new GuestSearchIdentity.Identity("cookie", "ip");
    private final GuestSearchAdmissionPolicy.Permit permit = new GuestSearchAdmissionPolicy.Permit("guest-test", identity);
    private final ChartSearchInputPattern pattern = new ChartSearchInputPattern("crypto", "binance", "BTCUSDT", "BINANCE",
        "1h", "spot", "BINANCE", 3, 0.9, "image", List.of(1, 2, 3));

    @BeforeEach
    void setUp() {
        when(admission.acquire(identity)).thenReturn(permit);
        when(availability.defaultEngineId()).thenReturn("v1");
    }

    @Test
    void passesOriginalImageAndEffectiveOptionsWithoutChatOrAccountReferences() throws Exception {
        var options = SearchEngineSearchRequest.forGuest("guest-test", "v1").searchOptions();
        Map<String, Object> context = Map.of("effectiveSearchOptionsHash", "hash", "opaque", "keep");
        when(engine.inputPatternOnce(any(), any(), any(), any())).thenReturn(new SearchEngineSearchResponse(
            "ok", "guest-test", null, null, pattern, null, context, options, "hash", null, null, List.of(), List.of(), List.of()));
        when(engine.resultsOnce(any(), any())).thenReturn(response("ok", null,
            Map.of("resultCount", 1, "results", List.of(Map.of("candidateListing", Map.of("listingId", "1"),
                "chartTarget", Map.of("listingId", "1"))))));
        var file = image();

        var result = service.search(identity, file);

        assertThat(result.status()).isEqualTo("SUCCEEDED");
        assertThat(result.inputPattern()).isEqualTo(pattern);
        var request = ArgumentCaptor.forClass(SearchEngineSearchRequest.class);
        var content = ArgumentCaptor.forClass(StoredChatAttachmentContent.class);
        var timeout = ArgumentCaptor.forClass(Duration.class);
        verify(engine).inputPatternOnce(request.capture(), eq("chart.png"), content.capture(), timeout.capture());
        assertThat(content.getValue().resource().getContentAsByteArray()).isEqualTo(file.getBytes());
        assertThat(request.getValue().accountTier()).isEqualTo(AccountTier.FREE);
        assertThat(request.getValue().threadId()).isNull();
        assertThat(request.getValue().userMessageId()).isNull();
        assertThat(request.getValue().imageRef()).isNull();
        assertThat(request.getValue().searchOptions().topK()).isEqualTo(20);
        assertThat(request.getValue().searchOptions().filters().timeframeMode()).isEqualTo("EXACT_TIMEFRAME");
        var resultsRequest = ArgumentCaptor.forClass(SearchEngineResultsRequest.class);
        verify(engine).resultsOnce(resultsRequest.capture(), any());
        assertThat(resultsRequest.getValue().searchContext()).isSameAs(context);
        assertThat(resultsRequest.getValue().searchOptions()).isSameAs(options);
        assertThat(timeout.getValue()).isPositive().isLessThanOrEqualTo(properties.timeout());
        verify(admission).finish(permit, false);
    }

    @Test
    void returnsNoMatchesAsACompletedBillableSearch() throws Exception {
        when(engine.inputPatternOnce(any(), any(), any(), any())).thenReturn(response("ok", pattern, null));
        when(engine.resultsOnce(any(), any())).thenReturn(response("not_found", null, Map.of("resultCount", 0, "results", List.of())));
        assertThat(service.search(identity, image()).status()).isEqualTo("NOT_FOUND");
        verify(admission).finish(permit, false);
    }

    @Test
    void stopsBeforeResultsWhenImageReplacementIsRequiredAndDoesNotExposeDiagnosticMessages() throws Exception {
        when(engine.inputPatternOnce(any(), any(), any(), any())).thenReturn(new SearchEngineSearchResponse(
            "needs_clarification", "guest-test", null, null, pattern, null, null, null, null,
            List.of(new SearchEngineSearchResponse.Warning("image_replacement_required", "private diagnostic")), List.of("image"), List.of()));
        var result = service.search(identity, image());
        assertThat(result.status()).isEqualTo("NEEDS_INPUT");
        assertThat(result.errorCode()).isEqualTo("IMAGE_REPLACEMENT_REQUIRED");
        assertThat(result.inputPattern()).isNull();
        assertThat(result.missingFields()).containsExactly("image");
        assertThat(result.warnings()).containsExactly(Map.of("code", "image_replacement_required"));
        verify(engine, never()).resultsOnce(any(), any());
        verify(admission).finish(permit, false);
    }

    @Test
    void refundsInvalidImageBeforeCallingTheEngine() {
        assertThatThrownBy(() -> service.search(identity, new MockMultipartFile("image", "x.png", "image/png", new byte[]{1, 2})))
            .isInstanceOf(ChatApiException.class);
        verify(engine, never()).inputPatternOnce(any(), any(), any(), any());
        verify(admission).finish(permit, true);
    }

    @Test
    void refundsEngineOutageAndDoesNotLeakDiagnosticText() throws Exception {
        when(engine.inputPatternOnce(any(), any(), any(), any())).thenThrow(SearchEngineRequestException.unavailable(new IllegalStateException("secret")));
        assertThatThrownBy(() -> service.search(identity, image())).isInstanceOfSatisfying(ChatApiException.class, error -> {
            assertThat(error.getCode()).isEqualTo("SEARCH_ENGINE_UNAVAILABLE");
            assertThat(error.getMessage()).doesNotContain("secret");
        });
        verify(admission).finish(permit, true);
    }

    @Test
    void rejectsMismatchedEffectiveOptionsBeforeResultsAndRefunds() throws Exception {
        var options = SearchEngineSearchRequest.forGuest("guest-test", "v1").searchOptions();
        when(engine.inputPatternOnce(any(), any(), any(), any())).thenReturn(new SearchEngineSearchResponse(
            "ok", "guest-test", null, null, pattern, null, Map.of("effectiveSearchOptionsHash", "other"),
            options, "hash", null, null, List.of(), List.of(), List.of()));
        assertThatThrownBy(() -> service.search(identity, image())).isInstanceOf(ChatApiException.class);
        verify(engine, never()).resultsOnce(any(), any());
        verify(admission).finish(permit, true);
    }

    @Test
    void aRejectedAdmissionDoesNotCallTheEngineOrReleaseAnotherRequestsPermit() {
        when(admission.acquire(identity)).thenThrow(new ChatApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
            "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "limit", Map.of()));
        assertThatThrownBy(() -> service.search(identity, null)).isInstanceOf(ChatApiException.class);
        verify(engine, never()).inputPatternOnce(any(), any(), any(), any());
        verify(admission, never()).finish(any(), any(Boolean.class));
    }

    private SearchEngineSearchResponse response(String status, ChartSearchInputPattern pattern, Map<String, Object> resultSet) {
        return new SearchEngineSearchResponse(status, "guest-test", null, null, pattern, resultSet,
            Map.of("schemaVersion", "v1"), null, null, List.of(), List.of(), List.of());
    }

    private MockMultipartFile image() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), "png", output);
        return new MockMultipartFile("image", "untrusted-name.jpg", "image/png", output.toByteArray());
    }
}
