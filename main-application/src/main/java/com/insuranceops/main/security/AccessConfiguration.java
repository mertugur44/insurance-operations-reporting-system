package com.insuranceops.main.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Configuration(proxyBeanMethods = false)
@Profile("oracle")
@ConditionalOnWebApplication
class AccessConfiguration {
    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    UserDetailsService users(JdbcClient jdbc) {
        return username -> jdbc.sql("""
                SELECT username, password_hash, role_name FROM app_user WHERE username = ?
                """).param(username).query((rs, row) -> User.withUsername(rs.getString("username"))
                .password(rs.getString("password_hash")).roles(rs.getString("role_name")).build())
                .optional().orElseThrow(() -> new UsernameNotFoundException("Unknown user"));
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(auth -> auth
                .requestMatchers("/login.html", "/login.js", "/workspace.css", "/mu.svg", "/csrf", "/health").permitAll()
                .requestMatchers("/api/audit", "/api/workspace/batch").hasRole("ADMIN")
                .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/claims/*/decision").hasAnyRole("CLAIMS", "ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/workspace/claims", "/api/claims/*", "/api/workspace/policies",
                        "/api/policies/*", "/api/session").authenticated()
                .requestMatchers("/api/**").hasAnyRole("OPERATIONS", "ADMIN")
                .requestMatchers("/", "/index.html", "/*.js").authenticated()
                .anyRequest().denyAll())
                .formLogin(form -> form.loginPage("/login.html").loginProcessingUrl("/login")
                        .defaultSuccessUrl("/", true).failureUrl("/login.html?error").permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login.html"))
                .exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/**"))
                        .defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint("/login.html"),
                                PathPatternRequestMatcher.withDefaults().matcher("/**")))
                .build();
    }
}

@RestController
@Profile("oracle")
class SessionController {
    @GetMapping("/health")
    String health() {
        return "ready";
    }

    @GetMapping("/csrf")
    CsrfToken csrf(CsrfToken token) {
        return token;
    }

    @GetMapping("/api/session")
    Session session(Authentication authentication) {
        return new Session(authentication.getName(),
                authentication.getAuthorities().iterator().next().getAuthority().substring("ROLE_".length()));
    }

    record Session(String username, String role) {}
}
