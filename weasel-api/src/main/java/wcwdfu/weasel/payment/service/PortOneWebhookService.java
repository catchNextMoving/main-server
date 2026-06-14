package wcwdfu.weasel.payment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException.NotFound;
import wcwdfu.weasel.payment.api.response.PortOneWebhookResponse;
import wcwdfu.weasel.payment.domain.PaymentWebhookEvent;
import wcwdfu.weasel.payment.infra.PaymentWebhookEventRepository;
import wcwdfu.weasel.payment.infra.PortOneJson;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.StandardWebhookVerifier;
import wcwdfu.weasel.payment.infra.VerifiedWebhook;

@Service
public class PortOneWebhookService {

    private static final Logger log = LoggerFactory.getLogger(PortOneWebhookService.class);
    private static final Set<String> PROCESSABLE_EVENT_TYPES = Set.of(
        "Transaction.Paid",
        "Transaction.Cancelled",
        "Transaction.PartialCancelled"
    );

    private final ObjectMapper objectMapper;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final PortOnePaymentClient portOnePaymentClient;
    private final PaymentWebhookDispatchService paymentWebhookDispatchService;
    private final StandardWebhookVerifier webhookVerifier;
    private final TransactionTemplate transactionTemplate;

    public PortOneWebhookService(
        ObjectMapper objectMapper,
        PaymentWebhookEventRepository webhookEventRepository,
        PortOnePaymentClient portOnePaymentClient,
        PaymentWebhookDispatchService paymentWebhookDispatchService,
        StandardWebhookVerifier webhookVerifier,
        TransactionTemplate transactionTemplate
    ) {
        this.objectMapper = objectMapper;
        this.webhookEventRepository = webhookEventRepository;
        this.portOnePaymentClient = portOnePaymentClient;
        this.paymentWebhookDispatchService = paymentWebhookDispatchService;
        this.webhookVerifier = webhookVerifier;
        this.transactionTemplate = transactionTemplate;
    }

    public PortOneWebhookResponse handle(String rawPayload, HttpHeaders headers) {
        if (rawPayload == null || rawPayload.isBlank()) {
            throw new IllegalArgumentException("PortOne webhook payload is required.");
        }

        VerifiedWebhook verifiedWebhook = webhookVerifier.verify(rawPayload, headers);
        ParsedWebhook parsed = parse(rawPayload, verifiedWebhook.webhookId());
        log.info(
            "PortOne webhook received: eventId={}, eventType={}, paymentId={}",
            parsed.eventId(),
            parsed.eventType(),
            parsed.paymentId()
        );
        Boolean registered = transactionTemplate.execute(status -> registerEvent(parsed, rawPayload));
        if (Boolean.FALSE.equals(registered)) {
            log.info("PortOne webhook ignored as duplicate: eventId={}", parsed.eventId());
            return new PortOneWebhookResponse(true, true, false, parsed.eventId(), parsed.paymentId());
        }

        if (parsed.paymentId() == null || parsed.paymentId().isBlank()) {
            markProcessed(parsed.eventId());
            log.info("PortOne webhook processed without payment lookup: eventId={}", parsed.eventId());
            return new PortOneWebhookResponse(true, false, true, parsed.eventId(), null);
        }

        if (!PROCESSABLE_EVENT_TYPES.contains(parsed.eventType())) {
            markProcessed(parsed.eventId());
            log.info(
                "PortOne webhook ignored for non-processable event type: eventId={}, eventType={}, paymentId={}",
                parsed.eventId(),
                parsed.eventType(),
                parsed.paymentId()
            );
            return new PortOneWebhookResponse(true, false, false, parsed.eventId(), parsed.paymentId());
        }

        PortOnePayment payment;
        try {
            payment = portOnePaymentClient.getPayment(parsed.paymentId());
        } catch (NotFound exception) {
            markProcessed(parsed.eventId());
            log.warn(
                "PortOne webhook ignored because payment was not found: eventId={}, paymentId={}",
                parsed.eventId(),
                parsed.paymentId()
            );
            return new PortOneWebhookResponse(true, false, false, parsed.eventId(), parsed.paymentId());
        }

        paymentWebhookDispatchService.confirmPreparedPayment(parsed.paymentId(), payment);
        markProcessed(parsed.eventId());
        log.info("PortOne webhook processed: eventId={}, paymentId={}", parsed.eventId(), parsed.paymentId());

        return new PortOneWebhookResponse(true, false, true, parsed.eventId(), parsed.paymentId());
    }

    private boolean registerEvent(ParsedWebhook parsed, String rawPayload) {
        if (webhookEventRepository.findByEventId(parsed.eventId()).isPresent()) {
            return false;
        }
        webhookEventRepository.save(new PaymentWebhookEvent(
            parsed.eventId(),
            parsed.eventType(),
            parsed.paymentId(),
            rawPayload
        ));
        return true;
    }

    private void markProcessed(String eventId) {
        transactionTemplate.executeWithoutResult(status -> {
            PaymentWebhookEvent event = webhookEventRepository.findByEventId(eventId)
                .orElseThrow(() -> new IllegalStateException("Payment webhook event not found: " + eventId));
            event.markProcessed();
        });
    }

    private ParsedWebhook parse(String rawPayload, String verifiedWebhookId) {
        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            String eventId = verifiedWebhookId;
            if (eventId == null || eventId.isBlank()) {
                eventId = PortOneJson.firstText(root, "webhookId", "eventId", "id");
            }
            if (eventId == null || eventId.isBlank()) {
                eventId = "sha256:" + sha256(rawPayload);
            }
            String eventType = PortOneJson.firstText(root, "type", "eventType");
            String paymentId = PortOneJson.textValue(root, "paymentId", null);
            return new ParsedWebhook(eventId, eventType, paymentId);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid PortOne webhook payload.", exception);
        }
    }

    private String sha256(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private record ParsedWebhook(
        String eventId,
        String eventType,
        String paymentId
    ) {
    }
}
