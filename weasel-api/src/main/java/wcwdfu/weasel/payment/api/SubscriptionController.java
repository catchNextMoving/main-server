package wcwdfu.weasel.payment.api;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.payment.api.request.ChangeSubscriptionPlanRequest;
import wcwdfu.weasel.payment.api.request.PrepareSubscriptionRequest;
import wcwdfu.weasel.payment.api.request.StartSubscriptionRequest;
import wcwdfu.weasel.payment.api.response.ChangeSubscriptionPlanResponse;
import wcwdfu.weasel.payment.api.response.CurrentSubscriptionResponse;
import wcwdfu.weasel.payment.api.response.PrepareSubscriptionResponse;
import wcwdfu.weasel.payment.api.response.CancelSubscriptionResponse;
import wcwdfu.weasel.payment.api.response.StartSubscriptionResponse;
import wcwdfu.weasel.payment.service.SubscriptionCancelService;
import wcwdfu.weasel.payment.service.SubscriptionPaymentService;
import wcwdfu.weasel.payment.service.SubscriptionPlanChangeService;
import wcwdfu.weasel.payment.service.SubscriptionQueryService;

@RestController
@RequestMapping("/api/v1/subscriptions")
public class SubscriptionController {

    private final SubscriptionPaymentService subscriptionPaymentService;
    private final SubscriptionCancelService subscriptionCancelService;
    private final SubscriptionPlanChangeService subscriptionPlanChangeService;
    private final SubscriptionQueryService subscriptionQueryService;

    public SubscriptionController(
        SubscriptionPaymentService subscriptionPaymentService,
        SubscriptionCancelService subscriptionCancelService,
        SubscriptionPlanChangeService subscriptionPlanChangeService,
        SubscriptionQueryService subscriptionQueryService
    ) {
        this.subscriptionPaymentService = subscriptionPaymentService;
        this.subscriptionCancelService = subscriptionCancelService;
        this.subscriptionPlanChangeService = subscriptionPlanChangeService;
        this.subscriptionQueryService = subscriptionQueryService;
    }

    @GetMapping("/me")
    public CurrentSubscriptionResponse current(@AuthenticationPrincipal OAuth2User user) {
        return subscriptionQueryService.current(user.getAttribute("sub"));
    }

    @PostMapping("/prepare")
    public PrepareSubscriptionResponse prepare(
        @AuthenticationPrincipal OAuth2User user,
        @RequestBody PrepareSubscriptionRequest request
    ) {
        return subscriptionPaymentService.prepare(user.getAttribute("sub"), request);
    }

    @PostMapping("/start")
    public StartSubscriptionResponse start(
        @AuthenticationPrincipal OAuth2User user,
        @RequestBody StartSubscriptionRequest request
    ) {
        return subscriptionPaymentService.start(user.getAttribute("sub"), request);
    }

    @PostMapping("/cancel")
    public CancelSubscriptionResponse cancel(@AuthenticationPrincipal OAuth2User user) {
        return subscriptionCancelService.cancel(user.getAttribute("sub"));
    }

    @PostMapping("/change-plan")
    public ChangeSubscriptionPlanResponse changePlan(
        @AuthenticationPrincipal OAuth2User user,
        @RequestBody ChangeSubscriptionPlanRequest request
    ) {
        return subscriptionPlanChangeService.changePlan(user.getAttribute("sub"), request);
    }
}
