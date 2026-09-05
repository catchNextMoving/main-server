package wcwdfu.weasel.global.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

@Configuration(proxyBeanMethods = false)
public class MonitoringSecurityConfig {

    @Bean
    @Order(0)
    SecurityFilterChain monitoringSecurityFilterChain(
        HttpSecurity http,
        @Value("${app.monitoring.enabled:false}") boolean enabled,
        @Value("${app.monitoring.password:}") String password
    ) throws Exception {
        http.securityMatcher("/actuator/prometheus")
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(cache -> cache.disable())
            .csrf(csrf -> csrf.disable());
        // A separately exposed endpoint must never fall through to application session login.
        if (!enabled) {
            http.authorizeHttpRequests(auth -> auth.anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions
                    .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.FORBIDDEN)));
            return http.build();
        }
        if (password.isBlank()) throw new IllegalArgumentException("Monitoring password must not be blank when monitoring is enabled");

        var encoder = new BCryptPasswordEncoder();
        var users = new InMemoryUserDetailsManager(User.withUsername("prometheus")
            .password(encoder.encode(password)).roles("MONITORING").build());
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);

        http.authenticationManager(new ProviderManager(provider))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/actuator/prometheus").hasRole("MONITORING")
                .anyRequest().denyAll())
            .httpBasic(Customizer.withDefaults());

        return http.build();
    }
}
