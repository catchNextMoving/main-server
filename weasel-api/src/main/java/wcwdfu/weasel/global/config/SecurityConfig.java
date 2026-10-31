package wcwdfu.weasel.global.config;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import wcwdfu.weasel.auth.service.CustomOidcUserService;
import wcwdfu.weasel.auth.service.CustomOAuth2UserService;
import wcwdfu.weasel.admin.batch.api.AdminAuthenticationEntryPoint;
import wcwdfu.weasel.community.api.CommunityAuthenticationEntryPoint;
import wcwdfu.weasel.tradingjournal.api.TradingJournalAuthenticationEntryPoint;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final CustomOAuth2UserService customOAuth2UserService;
    private final CustomOidcUserService customOidcUserService;
    private final FrontendProperties frontendProperties;
    private final CommunityAuthenticationEntryPoint communityAuthenticationEntryPoint;
    private final AdminAuthenticationEntryPoint adminAuthenticationEntryPoint;
    private final TradingJournalAuthenticationEntryPoint tradingJournalAuthenticationEntryPoint;

    public SecurityConfig(
        CustomOAuth2UserService customOAuth2UserService,
        CustomOidcUserService customOidcUserService,
        FrontendProperties frontendProperties,
        CommunityAuthenticationEntryPoint communityAuthenticationEntryPoint,
        AdminAuthenticationEntryPoint adminAuthenticationEntryPoint,
        TradingJournalAuthenticationEntryPoint tradingJournalAuthenticationEntryPoint
    ) {
        this.customOAuth2UserService = customOAuth2UserService;
        this.customOidcUserService = customOidcUserService;
        this.frontendProperties = frontendProperties;
        this.communityAuthenticationEntryPoint = communityAuthenticationEntryPoint;
        this.adminAuthenticationEntryPoint = adminAuthenticationEntryPoint;
        this.tradingJournalAuthenticationEntryPoint = tradingJournalAuthenticationEntryPoint;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(csrf -> csrf
                .spa()
                .ignoringRequestMatchers("/api/v1/payments/portone/webhook")
            )
            .authorizeHttpRequests(auth -> auth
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
            )
            .exceptionHandling(exceptions -> exceptions
                .defaultAuthenticationEntryPointFor(
                    communityAuthenticationEntryPoint,
                    request -> request.getRequestURI().startsWith("/api/v1/community/")
                )
                .defaultAuthenticationEntryPointFor(
                    adminAuthenticationEntryPoint,
                    request -> request.getRequestURI().startsWith("/api/v1/admin/")
                )
                .defaultAuthenticationEntryPointFor(
                    tradingJournalAuthenticationEntryPoint,
                    request -> request.getRequestURI().startsWith("/api/v1/trading-journal/")
                ))
            .oauth2Login(oauth2 -> oauth2
                .defaultSuccessUrl(frontendProperties.baseUrl() + "/auth/callback", true)
                .userInfoEndpoint(userInfo -> userInfo
                    .userService(customOAuth2UserService)
                    .oidcUserService(customOidcUserService)
                )
            )
            .logout(logout -> logout
                .logoutUrl("/api/v1/auth/logout")
                .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT))
                .invalidateHttpSession(true)
                .clearAuthentication(true)
                .deleteCookies("WEASEL_SESSION", "JSESSIONID")
            );

        return http.build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(frontendProperties.allowedOrigins());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
