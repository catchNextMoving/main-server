package wcwdfu.weasel.global.api

import java.util.stream.Stream
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.mockito.Mockito
import org.springframework.core.MethodParameter
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.multipart.support.MissingServletRequestPartException

@Tag("medium")
class RequiredRequestInputContractTest {
    @ParameterizedTest
    @MethodSource("requiredBodies")
    fun missingBodyIsRejectedBeforeCallingServices(controller: String, method: String, path: String, body: String) {
        val (mvc, dependencies) = controller(controller)
        val result = mvc.perform(request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest).andReturn()
        assertThat(result.resolvedException).isInstanceOf(HttpMessageNotReadableException::class.java)
        Mockito.verifyNoInteractions(*dependencies)
    }

    @ParameterizedTest
    @CsvSource(
        "admin.batch.api.AdminBatchController,/api/v1/admin/batch/binance/historical-recovery/tasks",
        "search.api.ChartSearchController,/api/v1/chart-search/stream"
    )
    fun missingQueryParameterIsRejectedBeforeCallingServices(controller: String, path: String) {
        val (mvc, dependencies) = controller(controller)
        val result = mvc.perform(get(path)).andExpect(status().isBadRequest).andReturn()
        assertThat(result.resolvedException).isInstanceOf(MissingServletRequestParameterException::class.java)
        Mockito.verifyNoInteractions(*dependencies)
    }

    @ParameterizedTest
    @CsvSource(
        "community.api.CommunityController,/api/v1/community/attachments/images",
        "search.api.GuestChartSearchController,/api/v1/public/chart-search"
    )
    fun missingFileIsRejectedBeforeCallingServices(controller: String, path: String) {
        val (mvc, dependencies) = controller(controller)
        val result = mvc.perform(multipart(path)).andExpect(status().isBadRequest).andReturn()
        assertThat(result.resolvedException).isInstanceOf(MissingServletRequestPartException::class.java)
        Mockito.verifyNoInteractions(*dependencies)
    }

    private fun controller(name: String): Pair<org.springframework.test.web.servlet.MockMvc, Array<Any>> {
        val constructor = Class.forName("wcwdfu.weasel.$name").constructors.single()
        val dependencies = constructor.parameterTypes.map { Mockito.mock(it) as Any }.toTypedArray()
        val principal = Mockito.mock(OAuth2User::class.java)
        val resolver = object : HandlerMethodArgumentResolver {
            override fun supportsParameter(parameter: MethodParameter): Boolean { return parameter.parameterType == OAuth2User::class.java }
            override fun resolveArgument(parameter: MethodParameter, container: ModelAndViewContainer?, request: NativeWebRequest, factory: WebDataBinderFactory?): Any { return principal }
        }
        val mvc = MockMvcBuilders.standaloneSetup(constructor.newInstance(*dependencies))
            .setCustomArgumentResolvers(resolver).build()
        return mvc to dependencies
    }

    companion object {
        @JvmStatic
        fun requiredBodies(): Stream<Arguments> {
            val endpoints = listOf(
                Triple("admin.batch.api.AdminBatchController", "POST", "/api/v1/admin/batch/binance/manual-requests"),
                Triple("admin.batch.api.AdminBatchController", "POST", "/api/v1/admin/batch/binance/historical-recovery/manual-requests"),
                Triple("admin.tradingjournal.api.AdminTradingJournalEntitlementController", "PUT", "/api/v1/admin/trading-journal/users/1/entitlement"),
                Triple("auth.api.AuthController", "PATCH", "/api/v1/auth/me"),
                Triple("payment.api.PaymentController", "POST", "/api/v1/payments/one-time/prepare"),
                Triple("payment.api.SubscriptionController", "POST", "/api/v1/subscriptions/change-plan"),
                Triple("payment.api.PortOneWebhookController", "POST", "/api/v1/payments/portone/webhook"),
                Triple("community.api.CommunityController", "POST", "/api/v1/community/posts"),
                Triple("community.api.CommunityController", "PATCH", "/api/v1/community/posts/1"),
                Triple("community.api.CommunityController", "POST", "/api/v1/community/posts/1/comments")
            )
            return endpoints.flatMap { (controller, method, path) ->
                val bodies = if (controller.endsWith("PortOneWebhookController")) listOf("") else listOf("", "null")
                bodies.map { Arguments.of(controller, method, path, it) }
            }.stream()
        }
    }
}
