package wcwdfu.weasel.payment.api

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import wcwdfu.weasel.payment.api.response.ChangeSubscriptionPlanResponse
import wcwdfu.weasel.payment.api.response.CurrentSubscriptionResponse
import wcwdfu.weasel.payment.api.response.PrepareSubscriptionResponse
import wcwdfu.weasel.payment.api.response.CancelSubscriptionResponse
import wcwdfu.weasel.payment.api.response.StartSubscriptionResponse

import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.*
import wcwdfu.weasel.payment.api.request.ChangeSubscriptionPlanRequest
import wcwdfu.weasel.payment.api.request.PrepareSubscriptionRequest
import wcwdfu.weasel.payment.api.request.StartSubscriptionRequest
import wcwdfu.weasel.payment.api.response.*
import wcwdfu.weasel.payment.service.SubscriptionCancelService
import wcwdfu.weasel.payment.service.SubscriptionPaymentService
import wcwdfu.weasel.payment.service.SubscriptionPlanChangeService
import wcwdfu.weasel.payment.service.SubscriptionQueryService

@RestController
@RequestMapping("/api/v1/subscriptions")
class SubscriptionController(
    private val subscriptionPaymentService: SubscriptionPaymentService,
    private val subscriptionCancelService: SubscriptionCancelService,
    private val subscriptionPlanChangeService: SubscriptionPlanChangeService,
    private val subscriptionQueryService: SubscriptionQueryService
) {
    @GetMapping("/me")
    fun current(@AuthenticationPrincipal user: OAuth2User): CurrentSubscriptionResponse? {
        return subscriptionQueryService.current(user.getAttribute<String>("sub"))
    }

    @PostMapping("/prepare")
    fun prepare(
        @AuthenticationPrincipal user: OAuth2User,
        @RequestBody request: PrepareSubscriptionRequest
    ): PrepareSubscriptionResponse? {
        return subscriptionPaymentService.prepare(user.getAttribute<String>("sub"), request)
    }

    @PostMapping("/start")
    fun start(
        @AuthenticationPrincipal user: OAuth2User,
        @RequestBody request: StartSubscriptionRequest
    ): StartSubscriptionResponse? { return subscriptionPaymentService.start(user.getAttribute<String>("sub"), request) }

    @PostMapping("/cancel")
    fun cancel(@AuthenticationPrincipal user: OAuth2User): CancelSubscriptionResponse? {
        return subscriptionCancelService.cancel(user.getAttribute<String>("sub"))
    }

    @PostMapping("/change-plan")
    fun changePlan(
        @AuthenticationPrincipal user: OAuth2User,
        @RequestBody request: ChangeSubscriptionPlanRequest
    ): ChangeSubscriptionPlanResponse? {
        return subscriptionPlanChangeService.changePlan(user.getAttribute<String>("sub"), request)
    }
}
