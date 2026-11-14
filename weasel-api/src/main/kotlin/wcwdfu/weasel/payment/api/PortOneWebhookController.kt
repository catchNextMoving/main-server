package wcwdfu.weasel.payment.api

import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.*
import wcwdfu.weasel.payment.api.response.PortOneWebhookResponse
import wcwdfu.weasel.payment.service.PortOneWebhookService

@RestController
@RequestMapping("/api/v1/payments/portone")
class PortOneWebhookController(private val portOneWebhookService: PortOneWebhookService) {
    @PostMapping("/webhook")
    fun webhook(
        @RequestBody rawPayload: String,
        @RequestHeader headers: HttpHeaders?
    ): PortOneWebhookResponse? { return portOneWebhookService.handle(rawPayload, headers) }
}
