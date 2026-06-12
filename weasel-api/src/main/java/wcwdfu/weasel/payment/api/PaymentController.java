package wcwdfu.weasel.payment.api;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.payment.api.request.ConfirmOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.request.PrepareOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.request.RefundOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.response.ConfirmOneTimePaymentResponse;
import wcwdfu.weasel.payment.api.response.PrepareOneTimePaymentResponse;
import wcwdfu.weasel.payment.api.response.RefundOneTimePaymentResponse;
import wcwdfu.weasel.payment.service.OneTimePaymentRefundService;
import wcwdfu.weasel.payment.service.OneTimePaymentService;

@RestController
@RequestMapping("/api/v1/payments/one-time")
public class PaymentController {

    private final OneTimePaymentService oneTimePaymentService;
    private final OneTimePaymentRefundService oneTimePaymentRefundService;

    public PaymentController(
        OneTimePaymentService oneTimePaymentService,
        OneTimePaymentRefundService oneTimePaymentRefundService
    ) {
        this.oneTimePaymentService = oneTimePaymentService;
        this.oneTimePaymentRefundService = oneTimePaymentRefundService;
    }

    @PostMapping("/prepare")
    public PrepareOneTimePaymentResponse prepare(
        @AuthenticationPrincipal OAuth2User user,
        @RequestBody PrepareOneTimePaymentRequest request
    ) {
        return oneTimePaymentService.prepare(user.getAttribute("sub"), request);
    }

    @PostMapping("/confirm")
    public ConfirmOneTimePaymentResponse confirm(
        @AuthenticationPrincipal OAuth2User user,
        @RequestBody ConfirmOneTimePaymentRequest request
    ) {
        return oneTimePaymentService.confirm(user.getAttribute("sub"), request);
    }

    @PostMapping("/refund")
    public RefundOneTimePaymentResponse refund(
        @AuthenticationPrincipal OAuth2User user,
        @RequestBody RefundOneTimePaymentRequest request
    ) {
        return oneTimePaymentRefundService.refund(user.getAttribute("sub"), request);
    }
}
