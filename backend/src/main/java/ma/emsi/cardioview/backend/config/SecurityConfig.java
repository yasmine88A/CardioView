package ma.emsi.cardioview.backend.config;

import ma.emsi.cardioview.backend.auth.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import static ma.emsi.cardioview.backend.domain.Role.*;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    DaoAuthenticationProvider authenticationProvider(AccountDetailsService accounts, PasswordEncoder encoder) {
        var provider = new DaoAuthenticationProvider(accounts);
        provider.setPasswordEncoder(encoder);
        return provider;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, DaoAuthenticationProvider provider,
                                             AccountDetailsService accounts, SecurityResponses responses) throws Exception {
        return http
                .authenticationProvider(provider)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/auth/csrf").permitAll()
                        // Canal machine : vérification du jeton dans le handshake, indépendamment de la session navigateur.
                        .requestMatchers(HttpMethod.GET, "/ws/iot").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/auth/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/seances/import").hasAnyRole(RESPONSABLE_DONNEES, OPERATEUR_SUIVI)
                        .requestMatchers(HttpMethod.GET, "/seances/{id}/bilan-import").hasAnyRole(RESPONSABLE_DONNEES, OPERATEUR_SUIVI)
                        .requestMatchers(HttpMethod.GET, "/seances", "/seances/{id}/historique").hasRole(OPERATEUR_SUIVI)
                        .requestMatchers(HttpMethod.POST, "/simulations", "/seances/{id}/executions").hasRole(OPERATEUR_SUIVI)
                        .requestMatchers(HttpMethod.GET, "/executions", "/executions/{id}", "/executions/{id}/mesures",
                                "/executions/{id}/surveillance", "/ws/suivi").hasRole(OPERATEUR_SUIVI)
                        .requestMatchers(HttpMethod.POST, "/executions/{id}/demarrer", "/executions/{id}/pause",
                                "/executions/{id}/reprendre", "/executions/{id}/arreter", "/executions/{id}/analyses").hasRole(OPERATEUR_SUIVI)
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> responses.error(response, 401,
                                "AUTHENTICATION_REQUIRED", "Une connexion valide est nécessaire."))
                        .accessDeniedHandler((request, response, error) -> responses.error(response, 403,
                                "ACCESS_DENIED", "Accès refusé ou jeton CSRF invalide.")))
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .formLogin(form -> form.loginPage("/auth/login").loginProcessingUrl("/auth/login")
                        .usernameParameter("login")
                        .successHandler((request, response, authentication) -> responses.write(response, 200,
                                ((CardioUser) authentication.getPrincipal()).profile()))
                        .failureHandler((request, response, error) -> {
                            new SecurityContextLogoutHandler().logout(request, response, null);
                            responses.error(response, 401, "INVALID_CREDENTIALS", "Identifiant ou mot de passe incorrect.");
                        }))
                .logout(logout -> logout.logoutUrl("/auth/logout").invalidateHttpSession(true)
                        .clearAuthentication(true).deleteCookies("JSESSIONID")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)))
                .httpBasic(AbstractHttpConfigurer::disable)
                .addFilterAfter(new ActiveAccountFilter(accounts, responses), SecurityContextHolderFilter.class)
                // CSRF, rotation d'identifiant de session et en-têtes de sécurité conservés.
                .build();
    }
}
