package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException.NotFound;
import wcwdfu.weasel.payment.config.PortOneWebhookProperties;
import wcwdfu.weasel.payment.api.response.PortOneWebhookResponse;
import wcwdfu.weasel.payment.domain.PaymentWebhookEvent;
import wcwdfu.weasel.payment.infra.PaymentWebhookEventRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.StandardWebhookVerifier;
import wcwdfu.weasel.payment.service.PaymentWebhookDispatchService;
import wcwdfu.weasel.payment.service.PortOneWebhookService;

@ExtendWith(MockitoExtension.class)
class PortOneWebhookServiceTest {

    private static final String WEBHOOK_SECRET = "whsec_" + Base64.getEncoder()
        .encodeToString("test-webhook-secret".getBytes(StandardCharsets.UTF_8));

    @Mock
    private PaymentWebhookEventRepository webhookEventRepository;

    @Mock
    private PortOnePaymentClient portOnePaymentClient;

    @Mock
    private PaymentWebhookDispatchService paymentWebhookDispatchService;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void handleIgnoresDuplicateWebhookEvent() {
        PortOneWebhookService service = service();
        PaymentWebhookEvent existing = new PaymentWebhookEvent("webhook-1", "Transaction.Paid", "payment-1", "{}");
        when(webhookEventRepository.findByEventId("webhook-1")).thenReturn(Optional.of(existing));
        executeTransactions();
        String payload = """
            {
              "type": "Transaction.Paid",
              "data": {
                "paymentId": "payment-1"
              }
            }
            """;

        PortOneWebhookResponse response = service.handle(payload, headers("webhook-1", payload));

        assertThat(response.received()).isTrue();
        assertThat(response.duplicate()).isTrue();
        assertThat(response.processed()).isFalse();
        verify(portOnePaymentClient, never()).getPayment(any());
        verify(paymentWebhookDispatchService, never()).confirmPreparedPayment(any(), any());
    }

    @Test
    void handleRefetchesPaymentAndAppliesPreparedTransaction() {
        PortOneWebhookService service = service();
        PaymentWebhookEvent event = new PaymentWebhookEvent("webhook-1", "Transaction.Paid", "payment-1", "{}");
        PortOnePayment payment = new PortOnePayment(
            "payment-1",
            "PAID",
            4900L,
            "KRW",
            Instant.parse("2026-06-09T00:00:00Z"),
            null,
            null
        );
        when(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty(), Optional.of(event));
        when(webhookEventRepository.save(any(PaymentWebhookEvent.class))).thenReturn(event);
        when(portOnePaymentClient.getPayment("payment-1")).thenReturn(payment);
        executeTransactions();
        String payload = """
            {
              "type": "Transaction.Paid",
              "data": {
                "paymentId": "payment-1"
              }
            }
            """;

        PortOneWebhookResponse response = service.handle(payload, headers("webhook-1", payload));

        assertThat(response.received()).isTrue();
        assertThat(response.duplicate()).isFalse();
        assertThat(response.processed()).isTrue();
        assertThat(response.paymentId()).isEqualTo("payment-1");
        assertThat(event.isProcessed()).isTrue();
        verify(portOnePaymentClient).getPayment("payment-1");
        verify(paymentWebhookDispatchService).confirmPreparedPayment("payment-1", payment);
    }

    @Test
    void handleIgnoresWebhookWhenPortOnePaymentIsNotFound() {
        PortOneWebhookService service = service();
        PaymentWebhookEvent event = new PaymentWebhookEvent("webhook-1", "Transaction.Paid", "payment-1", "{}");
        when(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty(), Optional.of(event));
        when(webhookEventRepository.save(any(PaymentWebhookEvent.class))).thenReturn(event);
        when(portOnePaymentClient.getPayment("payment-1")).thenThrow(NotFound.create(
            HttpStatus.NOT_FOUND,
            "Not Found",
            HttpHeaders.EMPTY,
            new byte[0],
            StandardCharsets.UTF_8
        ));
        executeTransactions();
        String payload = """
            {
              "type": "Transaction.Paid",
              "data": {
                "paymentId": "payment-1"
              }
            }
            """;

        PortOneWebhookResponse response = service.handle(payload, headers("webhook-1", payload));

        assertThat(response.received()).isTrue();
        assertThat(response.duplicate()).isFalse();
        assertThat(response.processed()).isFalse();
        assertThat(response.paymentId()).isEqualTo("payment-1");
        assertThat(event.isProcessed()).isTrue();
        verify(portOnePaymentClient).getPayment("payment-1");
        verify(paymentWebhookDispatchService, never()).confirmPreparedPayment(any(), any());
    }

    @Test
    void handleIgnoresNonProcessablePaymentWebhook() {
        PortOneWebhookService service = service();
        PaymentWebhookEvent event = new PaymentWebhookEvent("webhook-1", "Transaction.Ready", "payment-1", "{}");
        when(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty(), Optional.of(event));
        when(webhookEventRepository.save(any(PaymentWebhookEvent.class))).thenReturn(event);
        executeTransactions();
        String payload = """
            {
              "type": "Transaction.Ready",
              "data": {
                "paymentId": "payment-1"
              }
            }
            """;

        PortOneWebhookResponse response = service.handle(payload, headers("webhook-1", payload));

        assertThat(response.received()).isTrue();
        assertThat(response.duplicate()).isFalse();
        assertThat(response.processed()).isFalse();
        assertThat(response.paymentId()).isEqualTo("payment-1");
        assertThat(event.isProcessed()).isTrue();
        verify(portOnePaymentClient, never()).getPayment(any());
        verify(paymentWebhookDispatchService, never()).confirmPreparedPayment(any(), any());
    }

    @Test
    void handleStoresAndProcessesNonPaymentWebhookWithoutPortOneLookup() {
        PortOneWebhookService service = service();
        PaymentWebhookEvent event = new PaymentWebhookEvent("webhook-1", "Store.Updated", null, "{}");
        when(webhookEventRepository.findByEventId("webhook-1"))
            .thenReturn(Optional.empty(), Optional.of(event));
        when(webhookEventRepository.save(any(PaymentWebhookEvent.class))).thenReturn(event);
        executeTransactions();
        String payload = """
            {
              "type": "Store.Updated",
              "data": {}
            }
            """;

        PortOneWebhookResponse response = service.handle(payload, headers("webhook-1", payload));

        assertThat(response.received()).isTrue();
        assertThat(response.processed()).isTrue();
        assertThat(response.paymentId()).isNull();
        assertThat(event.isProcessed()).isTrue();
        verify(portOnePaymentClient, never()).getPayment(any());
        verify(paymentWebhookDispatchService, never()).confirmPreparedPayment(any(), any());
    }

    private PortOneWebhookService service() {
        return new PortOneWebhookService(
            new ObjectMapper(),
            webhookEventRepository,
            portOnePaymentClient,
            paymentWebhookDispatchService,
            new StandardWebhookVerifier(new PortOneWebhookProperties(WEBHOOK_SECRET)),
            transactionTemplate
        );
    }

    private HttpHeaders headers(String webhookId, String payload) {
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        HttpHeaders headers = new HttpHeaders();
        headers.add("webhook-id", webhookId);
        headers.add("webhook-timestamp", timestamp);
        headers.add("webhook-signature", "v1," + signature(webhookId, timestamp, payload));
        return headers;
    }

    private String signature(String webhookId, String timestamp, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec("test-webhook-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signedContent = webhookId + "." + timestamp + "." + payload;
            return Base64.getEncoder().encodeToString(mac.doFinal(signedContent.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void executeTransactions() {
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback callback = invocation.getArgument(0);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        lenient().doAnswer(invocation -> {
            Consumer<TransactionStatus> callback = invocation.getArgument(0);
            callback.accept(new SimpleTransactionStatus());
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }
}
