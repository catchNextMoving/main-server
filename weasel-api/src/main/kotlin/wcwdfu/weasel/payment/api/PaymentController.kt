package wcwdfu.weasel.payment.api

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import wcwdfu.weasel.payment.api.request.ConfirmOneTimePaymentRequest
import wcwdfu.weasel.payment.api.request.PrepareOneTimePaymentRequest
import wcwdfu.weasel.payment.api.request.RefundOneTimePaymentRequest
import wcwdfu.weasel.payment.api.response.ConfirmOneTimePaymentResponse
import wcwdfu.weasel.payment.api.response.PrepareOneTimePaymentResponse
import wcwdfu.weasel.payment.api.response.RefundOneTimePaymentResponse
import wcwdfu.weasel.payment.service.OneTimePaymentRefundService
import wcwdfu.weasel.payment.service.OneTimePaymentService

@RestController
@RequestMapping("/api/v1/payments/one-time")
class PaymentController(
    private val oneTimePaymentService: OneTimePaymentService,
    private val oneTimePaymentRefundService: OneTimePaymentRefundService
) {
    @PostMapping("/prepare")
    fun prepare(
        @AuthenticationPrincipal user: OAuth2User,
        @RequestBody request: PrepareOneTimePaymentRequest
    ): PrepareOneTimePaymentResponse? {
        return oneTimePaymentService.prepare(user.getAttribute<String>("sub"), request)
    }

    @PostMapping("/confirm")
    fun confirm(
        @AuthenticationPrincipal user: OAuth2User,
        @RequestBody request: ConfirmOneTimePaymentRequest
    ): ConfirmOneTimePaymentResponse? {
        return oneTimePaymentService.confirm(user.getAttribute<String>("sub"), request)
    }

    @PostMapping("/refund")
    fun refund(
        @AuthenticationPrincipal user: OAuth2User,
        @RequestBody request: RefundOneTimePaymentRequest
    ): RefundOneTimePaymentResponse? {
        return oneTimePaymentRefundService.refund(user.getAttribute<String>("sub"), request)
    }
}
