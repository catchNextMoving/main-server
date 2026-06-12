package wcwdfu.weasel.payment.infra;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;

@Component
public class PortOnePaymentClient {

    private static final String BASE_URL = "https://api.portone.io";

    private final RestClient restClient;
    private final PortOnePaymentProperties properties;

    public PortOnePaymentClient(PortOnePaymentProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.builder()
            .baseUrl(BASE_URL)
            .defaultHeader(HttpHeaders.CONTENT_TYPE, "application/json")
            .build();
    }

    public PortOnePayment getPayment(String paymentId) {
        properties.validateReady();
        JsonNode payment = restClient.get()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .queryParam("storeId", properties.storeId())
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .retrieve()
            .body(JsonNode.class);

        return new PortOnePayment(
            textValue(payment, "paymentId", paymentId),
            requiredTextValue(payment, "status"),
            amountValue(payment),
            textValue(payment, "currency", "KRW"),
            instantValue(payment, "paidAt"),
            cancellationId(payment),
            cancellationInstant(payment)
        );
    }

    public PortOnePaymentCancellation cancelPayment(String paymentId, String reason, long currentCancellableAmount) {
        properties.validateReady();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("storeId", properties.storeId());
        body.put("reason", reason);
        body.put("currentCancellableAmount", currentCancellableAmount);

        JsonNode response = restClient.post()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .path("/cancel")
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .body(JsonNode.class);

        JsonNode cancellation = findNode(response, "cancellation");
        JsonNode target = cancellation == null ? response : cancellation;
        return new PortOnePaymentCancellation(
            textValue(target, "id", textValue(target, "cancellationId", null)),
            requiredTextValue(target, "status"),
            instantValue(target, "cancelledAt"),
            textValue(target, "failureReason", null)
        );
    }

    public PortOnePayment payWithBillingKey(
        String paymentId,
        String billingKey,
        String orderName,
        String customerId,
        long amount,
        String currency
    ) {
        properties.validateReady();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("billingKey", billingKey);
        body.put("orderName", orderName);
        body.put("customer", Map.of("id", customerId));
        body.put("amount", Map.of("total", amount));
        body.put("currency", currency);

        JsonNode payment = restClient.post()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .path("/billing-key")
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .body(JsonNode.class);

        return new PortOnePayment(
            textValue(payment, "paymentId", paymentId),
            requiredTextValue(payment, "status"),
            amountValue(payment),
            textValue(payment, "currency", currency),
            instantValue(payment, "paidAt"),
            cancellationId(payment),
            cancellationInstant(payment)
        );
    }

    public PortOneScheduledPayment scheduleBillingKeyPayment(
        String paymentId,
        String billingKey,
        String orderName,
        String customerId,
        long amount,
        String currency,
        Instant timeToPay
    ) {
        properties.validateReady();
        Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("billingKey", billingKey);
        payment.put("orderName", orderName);
        payment.put("customer", Map.of("id", customerId));
        payment.put("amount", Map.of("total", amount));
        payment.put("currency", currency);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("payment", payment);
        body.put("timeToPay", timeToPay.toString());

        restClient.post()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .path("/schedule")
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .body(JsonNode.class);

        return new PortOneScheduledPayment(paymentId, timeToPay);
    }

    public void cancelScheduledPayment(String paymentId) {
        properties.validateReady();
        restClient.delete()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .path("/schedule")
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .retrieve()
            .toBodilessEntity();
    }

    private long amountValue(JsonNode node) {
        Long direct = longValue(node, "totalAmount");
        if (direct != null) {
            return direct;
        }
        JsonNode amount = findNode(node, "amount");
        if (amount != null) {
            Long total = longValue(amount, "total");
            if (total != null) {
                return total;
            }
            Long paid = longValue(amount, "paid");
            if (paid != null) {
                return paid;
            }
        }
        throw new IllegalStateException("PortOne payment response does not contain payment amount.");
    }

    private String requiredTextValue(JsonNode node, String fieldName) {
        String value = textValue(node, fieldName, null);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("PortOne payment response does not contain " + fieldName + ".");
        }
        return value;
    }

    private String textValue(JsonNode node, String fieldName, String defaultValue) {
        JsonNode found = findNode(node, fieldName);
        if (found != null && found.isTextual()) {
            return found.asText();
        }
        return defaultValue;
    }

    private Long longValue(JsonNode node, String fieldName) {
        JsonNode found = findNode(node, fieldName);
        if (found != null && found.isNumber()) {
            return found.asLong();
        }
        return null;
    }

    private Instant instantValue(JsonNode node, String fieldName) {
        String value = textValue(node, fieldName, null);
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }

    private String cancellationId(JsonNode node) {
        JsonNode cancellation = latestSucceededCancellation(node);
        if (cancellation == null) {
            return null;
        }
        return textValue(cancellation, "id", textValue(cancellation, "cancellationId", null));
    }

    private Instant cancellationInstant(JsonNode node) {
        JsonNode cancellation = latestSucceededCancellation(node);
        if (cancellation == null) {
            return null;
        }
        Instant cancelledAt = instantValue(cancellation, "cancelledAt");
        return cancelledAt == null ? instantValue(cancellation, "canceledAt") : cancelledAt;
    }

    private JsonNode latestSucceededCancellation(JsonNode node) {
        JsonNode cancellations = findNode(node, "cancellations");
        if (cancellations != null && cancellations.isArray()) {
            JsonNode latest = null;
            for (JsonNode cancellation : cancellations) {
                String status = textValue(cancellation, "status", null);
                if ("SUCCEEDED".equals(status)) {
                    latest = cancellation;
                }
            }
            return latest;
        }
        JsonNode cancellation = findNode(node, "cancellation");
        if (cancellation != null && "SUCCEEDED".equals(textValue(cancellation, "status", null))) {
            return cancellation;
        }
        return null;
    }

    private JsonNode findNode(JsonNode node, String fieldName) {
        if (node == null) {
            return null;
        }
        JsonNode direct = node.get(fieldName);
        if (direct != null) {
            return direct;
        }
        for (JsonNode child : node) {
            JsonNode found = findNode(child, fieldName);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
