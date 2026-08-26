package wcwdfu.weasel.payment.infra;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;
import wcwdfu.weasel.payment.domain.PaymentCustomer;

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
        PortOnePaymentResponse payment = restClient.get()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .queryParam("storeId", properties.storeId())
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .retrieve()
            .body(PortOnePaymentResponse.class);

        return toPayment(paymentId, payment);
    }

    public PortOnePaymentCancellation cancelPayment(String paymentId, String reason, long currentCancellableAmount) {
        properties.validateReady();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("storeId", properties.storeId());
        body.put("reason", reason);
        body.put("currentCancellableAmount", currentCancellableAmount);

        CancelPaymentResponse response = restClient.post()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .path("/cancel")
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .body(CancelPaymentResponse.class);

        PortOnePaymentCancellationResponse cancellation = requireCancellation(response);
        return new PortOnePaymentCancellation(
            firstNonBlank(cancellation.id(), cancellation.cancellationId(), cancellation.pgCancellationId()),
            required(cancellation.status(), "PortOne cancellation response does not contain status."),
            firstNonNull(cancellation.cancelledAt(), cancellation.canceledAt()),
            cancellation.failureReason()
        );
    }

    public PortOnePayment payWithBillingKey(
        String paymentId,
        String billingKey,
        String orderName,
        PaymentCustomer customer,
        long amount,
        String currency
    ) {
        properties.validateReady();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("billingKey", billingKey);
        body.put("orderName", orderName);
        body.put("customer", customerPayload(customer));
        body.put("amount", Map.of("total", amount));
        body.put("currency", currency);

        PayWithBillingKeyResponse response = restClient.post()
            .uri(uriBuilder -> uriBuilder
                .path("/payments/")
                .pathSegment(paymentId)
                .path("/billing-key")
                .build()
            )
            .header(HttpHeaders.AUTHORIZATION, "PortOne " + properties.apiSecret())
            .body(body)
            .retrieve()
            .body(PayWithBillingKeyResponse.class);

        return toPayment(paymentId, requirePayment(response));
    }

    public PortOneScheduledPayment scheduleBillingKeyPayment(
        String paymentId,
        String billingKey,
        String orderName,
        PaymentCustomer customer,
        long amount,
        String currency,
        Instant timeToPay
    ) {
        properties.validateReady();
        Map<String, Object> payment = new LinkedHashMap<>();
        payment.put("billingKey", billingKey);
        payment.put("orderName", orderName);
        payment.put("customer", customerPayload(customer));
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
            .toBodilessEntity();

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

    private Map<String, Object> customerPayload(PaymentCustomer customer) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", customer.id());
        payload.put("name", Map.of("full", customer.fullName()));
        payload.put("phoneNumber", customer.phoneNumber());
        payload.put("email", customer.email());
        return payload;
    }

    private PortOnePayment toPayment(String paymentId, PortOnePaymentResponse payment) {
        if (payment == null) {
            throw new IllegalStateException("PortOne payment response is empty.");
        }
        PortOnePaymentCancellationResponse cancellation = latestSucceededCancellation(payment);
        return new PortOnePayment(
            firstNonBlank(payment.id(), payment.paymentId(), paymentId),
            required(payment.status(), "PortOne payment response does not contain status."),
            amountValue(payment),
            firstNonBlank(payment.currency(), "KRW"),
            payment.paidAt(),
            cancellationId(cancellation),
            cancellationInstant(cancellation)
        );
    }

    private long amountValue(PortOnePaymentResponse payment) {
        if (payment.totalAmount() != null) {
            return payment.totalAmount();
        }
        if (payment.amount() != null) {
            if (payment.amount().total() != null) {
                return payment.amount().total();
            }
            if (payment.amount().paid() != null) {
                return payment.amount().paid();
            }
        }
        throw new IllegalStateException("PortOne payment response does not contain payment amount.");
    }

    private PortOnePaymentResponse requirePayment(PayWithBillingKeyResponse response) {
        if (response == null || response.payment() == null) {
            throw new IllegalStateException("PortOne billing payment response does not contain payment.");
        }
        return response.payment();
    }

    private PortOnePaymentCancellationResponse requireCancellation(CancelPaymentResponse response) {
        if (response == null || response.cancellation() == null) {
            throw new IllegalStateException("PortOne cancellation response does not contain cancellation.");
        }
        return response.cancellation();
    }

    private String required(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(message);
        }
        return value;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    @SafeVarargs
    private final <T> T firstNonNull(T... values) {
        for (T value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private String cancellationId(PortOnePaymentCancellationResponse cancellation) {
        if (cancellation == null) {
            return null;
        }
        return firstNonBlank(cancellation.id(), cancellation.cancellationId(), cancellation.pgCancellationId());
    }

    private Instant cancellationInstant(PortOnePaymentCancellationResponse cancellation) {
        if (cancellation == null) {
            return null;
        }
        return firstNonNull(cancellation.cancelledAt(), cancellation.canceledAt());
    }

    private PortOnePaymentCancellationResponse latestSucceededCancellation(PortOnePaymentResponse payment) {
        if (payment.cancellations() != null) {
            PortOnePaymentCancellationResponse latest = null;
            for (PortOnePaymentCancellationResponse cancellation : payment.cancellations()) {
                if (cancellation != null && "SUCCEEDED".equals(cancellation.status())) {
                    latest = cancellation;
                }
            }
            return latest;
        }
        PortOnePaymentCancellationResponse cancellation = payment.cancellation();
        if (cancellation != null && "SUCCEEDED".equals(cancellation.status())) {
            return cancellation;
        }
        return null;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PortOnePaymentResponse(
        String id,
        String paymentId,
        String status,
        Long totalAmount,
        PortOnePaymentAmountResponse amount,
        String currency,
        Instant paidAt,
        List<PortOnePaymentCancellationResponse> cancellations,
        PortOnePaymentCancellationResponse cancellation
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PortOnePaymentAmountResponse(
        Long total,
        Long paid
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PayWithBillingKeyResponse(
        PortOnePaymentResponse payment
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CancelPaymentResponse(
        PortOnePaymentCancellationResponse cancellation
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PortOnePaymentCancellationResponse(
        String id,
        String cancellationId,
        String pgCancellationId,
        String status,
        Instant cancelledAt,
        Instant canceledAt,
        String failureReason
    ) {
    }

}
