package wcwdfu.weasel.payment.api;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.payment.api.response.PortOneWebhookResponse;
import wcwdfu.weasel.payment.service.PortOneWebhookService;

@RestController
@RequestMapping("/api/v1/payments/portone")
public class PortOneWebhookController {

    private final PortOneWebhookService portOneWebhookService;

    public PortOneWebhookController(PortOneWebhookService portOneWebhookService) {
        this.portOneWebhookService = portOneWebhookService;
    }

    @PostMapping("/webhook")
    public PortOneWebhookResponse webhook(
        @RequestBody String rawPayload,
        @RequestHeader HttpHeaders headers
    ) {
        return portOneWebhookService.handle(rawPayload, headers);
    }
}
