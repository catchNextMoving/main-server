package wcwdfu.weasel.global.config

import jakarta.servlet.DispatcherType
import jakarta.servlet.http.HttpServletRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import wcwdfu.weasel.admin.batch.api.AdminAuthenticationEntryPoint
import wcwdfu.weasel.auth.service.CustomOAuth2UserService
import wcwdfu.weasel.auth.service.CustomOidcUserService
import wcwdfu.weasel.community.api.CommunityAuthenticationEntryPoint
import wcwdfu.weasel.tradingjournal.api.TradingJournalAuthenticationEntryPoint

@Configuration
@EnableWebSecurity
class SecurityConfig(
    private val customOAuth2UserService: CustomOAuth2UserService,
    private val customOidcUserService: CustomOidcUserService,
    private val frontendProperties: FrontendProperties,
    private val communityAuthenticationEntryPoint: CommunityAuthenticationEntryPoint,
    private val adminAuthenticationEntryPoint: AdminAuthenticationEntryPoint,
    private val tradingJournalAuthenticationEntryPoint: TradingJournalAuthenticationEntryPoint
) {
    @Bean
    @kotlin.Throws(Exception::class)
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain? {
        http
            .cors(Customizer { cors ->
                cors!!.configurationSource(
                    corsConfigurationSource()
                )
            })
            .csrf(Customizer { csrf ->
                csrf!!
                    .spa()
                    .ignoringRequestMatchers("/api/v1/payments/portone/webhook")
            }
            )
            .authorizeHttpRequests(Customizer { auth ->
                auth
                    .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                    .requestMatchers("/", "/error").permitAll()
                    .requestMatchers(
                        HttpMethod.GET,
                        "/actuator/health/liveness",
                        "/actuator/health/readiness"
                    ).permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/public/**").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/public/chart-search").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/market/**").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/community/**").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/payments/portone/webhook").permitAll()
                    .requestMatchers("/api/v1/admin/**").authenticated()
                    .requestMatchers("/api/v1/community/**").authenticated()
                    .requestMatchers("/api/v1/auth/**").authenticated()
                    .anyRequest().authenticated()
            }
            )
            .exceptionHandling(Customizer { exceptions ->
                exceptions!!
                    .defaultAuthenticationEntryPointFor(
                        communityAuthenticationEntryPoint,
                        RequestMatcher { request: HttpServletRequest ->
                            request.getRequestURI().startsWith("/api/v1/community/")
                        }
                    )
                    .defaultAuthenticationEntryPointFor(
                        adminAuthenticationEntryPoint,
                        RequestMatcher { request: HttpServletRequest ->
                            request.getRequestURI().startsWith("/api/v1/admin/")
                        }
                    )
                    .defaultAuthenticationEntryPointFor(
                        tradingJournalAuthenticationEntryPoint,
                        RequestMatcher { request: HttpServletRequest ->
                            request.getRequestURI().startsWith("/api/v1/trading-journal/")
                        }
                    )
            })
            .oauth2Login(Customizer { oauth2 ->
                oauth2!!
                    .defaultSuccessUrl(frontendProperties.baseUrl() + "/auth/callback", true)
                    .userInfoEndpoint(Customizer { userInfo ->
                        userInfo
                            .userService(customOAuth2UserService)
                            .oidcUserService(customOidcUserService)
                    }
                    )
            }
            )
            .logout(Customizer { logout ->
                logout!!
                    .logoutUrl("/api/v1/auth/logout")
                    .logoutSuccessHandler(HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT))
                    .invalidateHttpSession(true)
                    .clearAuthentication(true)
                    .deleteCookies("WEASEL_SESSION", "JSESSIONID")
            }
            )

        return http.build()
    }

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource {
        val configuration = CorsConfiguration()
        configuration.setAllowedOrigins(frontendProperties.allowedOrigins())
        configuration.setAllowedMethods(mutableListOf<String>("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"))
        configuration.setAllowedHeaders(mutableListOf<String>("*"))
        configuration.setAllowCredentials(true)

        val source = UrlBasedCorsConfigurationSource()
        source.registerCorsConfiguration("/**", configuration)
        return source
    }
}
