package wcwdfu.weasel.global.config

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.authentication.dao.DaoAuthenticationProvider
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.*
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.userdetails.User
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.HttpStatusEntryPoint

@Configuration(proxyBeanMethods = false)
class MonitoringSecurityConfig {
    @Bean
    @Order(0)
    @kotlin.Throws(Exception::class)
    fun monitoringSecurityFilterChain(
        http: HttpSecurity,
        @Value("\${app.monitoring.enabled:false}") enabled: Boolean,
        @Value("\${app.monitoring.password:}") password: String
    ): SecurityFilterChain? {
        http.securityMatcher("/actuator/prometheus")
            .sessionManagement(Customizer { session ->
                session!!.sessionCreationPolicy(
                    SessionCreationPolicy.STATELESS
                )
            })
            .requestCache(Customizer { cache -> cache!!.disable() })
            .csrf(Customizer { csrf -> csrf!!.disable() })
        // A separately exposed endpoint must never fall through to application session login.
        if (!enabled) {
            http.authorizeHttpRequests(Customizer { auth ->
                auth.anyRequest().denyAll()
            })
                .exceptionHandling(Customizer { exceptions ->
                    exceptions!!
                        .authenticationEntryPoint(HttpStatusEntryPoint(HttpStatus.FORBIDDEN))
                })
            return http.build()
        }
        require(!password.isJavaBlank()) { "Monitoring password must not be blank when monitoring is enabled" }

        val encoder = BCryptPasswordEncoder()
        val users = InMemoryUserDetailsManager(
            User.withUsername("prometheus")
                .password(encoder.encode(password)).roles("MONITORING").build()
        )
        val provider = DaoAuthenticationProvider(users)
        provider.setPasswordEncoder(encoder)

        http.authenticationManager(ProviderManager(provider))
            .authorizeHttpRequests(Customizer { auth ->
                auth
                    .requestMatchers(HttpMethod.GET, "/actuator/prometheus").hasRole("MONITORING")
                    .anyRequest().denyAll()
            })
            .httpBasic(Customizer.withDefaults<HttpBasicConfigurer<HttpSecurity?>?>())

        return http.build()
    }
}
