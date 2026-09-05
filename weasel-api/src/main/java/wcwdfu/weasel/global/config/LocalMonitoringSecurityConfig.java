package wcwdfu.weasel.global.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile("local")
@ConditionalOnProperty(name = "app.monitoring.enabled", havingValue = "true")
public class LocalMonitoringSecurityConfig {

    @Bean
    @Order(0)
    SecurityFilterChain localMonitoringSecurityFilterChain(
        HttpSecurity http,
        @Value("${app.monitoring.password}") String password
    ) throws Exception {
        if (password.isBlank()) throw new IllegalArgumentException("Local monitoring password must not be blank");

        var encoder = new BCryptPasswordEncoder();
        var users = new InMemoryUserDetailsManager(User.withUsername("prometheus")
            .password(encoder.encode(password)).roles("MONITORING").build());
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);

        http.securityMatcher("/actuator/prometheus")
            .authenticationManager(new ProviderManager(provider))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/actuator/prometheus").hasRole("MONITORING")
                .anyRequest().denyAll())
            .httpBasic(Customizer.withDefaults())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(cache -> cache.disable())
            .csrf(csrf -> csrf.disable());

        return http.build();
    }
}
