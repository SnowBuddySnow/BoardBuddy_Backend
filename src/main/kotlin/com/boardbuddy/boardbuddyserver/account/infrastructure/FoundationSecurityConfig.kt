package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.common.config.WebCorsProperties
import com.boardbuddy.boardbuddyserver.common.config.PrometheusScrapeAuthenticationFilter
import com.boardbuddy.boardbuddyserver.common.config.FeatureAvailabilityProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import tools.jackson.databind.ObjectMapper

@Configuration
@EnableConfigurationProperties(FoundationAuthProperties::class, WebCorsProperties::class, FeatureAvailabilityProperties::class)
class FoundationSecurityConfig(
    private val jwtAuthenticationFilter: FoundationJwtAuthenticationFilter,
    private val developerAgentAuthenticationFilter: com.boardbuddy.boardbuddyserver.developer.infrastructure.DeveloperAgentAuthenticationFilter,
    private val prometheusScrapeAuthenticationFilter: PrometheusScrapeAuthenticationFilter,
    private val objectMapper: ObjectMapper,
    private val webCorsProperties: WebCorsProperties,
    private val features: FeatureAvailabilityProperties
) {

    @Bean
    fun foundationSecurityFilterChain(
        http: HttpSecurity,
        corsConfigurationSource: CorsConfigurationSource
    ): SecurityFilterChain {
        http
            .csrf { it.disable() }
            .cors { cors -> cors.configurationSource(corsConfigurationSource) }
            .sessionManagement { session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { auth ->
                if (!features.seasonHouseReservationsEnabled) {
                    // Deny every method and role, including direct member/guest/admin requests.
                    // Do not block crew/profile APIs needed by the event-only release.
                    auth.requestMatchers(
                        "/api/crews/*/reservations", "/api/crews/*/reservations/**",
                        "/api/crews/*/calendar", "/api/crews/*/calendar/**",
                        "/api/crews/*/usage-statistics", "/api/users/me/reservations",
                        "/api/reservations", "/api/reservations/**",
                        "/api/season-houses", "/api/season-houses/**",
                        "/api/season-house-invitations", "/api/season-house-invitations/**",
                        "/api/public/season-house-invitations", "/api/public/season-house-invitations/**",
                        "/api/guests", "/api/guests/**", "/api/public/season-guests/**"
                    ).denyAll()
                }
                auth
                    .requestMatchers(PrometheusScrapeAuthenticationFilter.PROMETHEUS_PATH)
                    .hasAuthority(PrometheusScrapeAuthenticationFilter.METRICS_AUTHORITY)
                    .requestMatchers(HttpMethod.GET, "/api/app-config", "/api/feature-flags", "/api/signup-policy", "/api/schools", "/api/public/events", "/api/public/events/*").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/public/guest-invitations/preview",
                        "/api/public/season-guests/phone", "/api/public/season-guests/phone/confirm",
                        "/api/public/season-guests/availability", "/api/public/season-guests/admission",
                        "/api/public/season-guests/reservations", "/api/public/season-guests/reservations/lookup",
                        "/api/public/crew-invitations/preview",
                        "/api/public/season-house-invitations/preview",
                        "/api/public/event-guest-verification/preview",
                        "/api/public/event-guest-verification/phone",
                        "/api/public/event-guest-verification/phone/confirm",
                        "/api/public/event-guest-applications",
                        "/api/public/event-guest-applications/admission",
                        "/api/public/event-guest-applications/lookup",
                        "/api/public/event-guest-applications/cancel",
                        "/api/public/events/*/non-member/phone",
                        "/api/public/events/*/non-member/phone/confirm",
                        "/api/public/events/*/non-member/apply",
                        "/api/public/events/*/non-member/admission",
                        "/api/public/non-member-applications/lookup/phone",
                        "/api/public/non-member-applications/lookup/confirm",
                        "/api/public/non-member-applications/cancel"
                    ).permitAll()
                    .requestMatchers(
                        "/api/auth/**",
                        "/api/accounts/school-email-verifications/activate",
                        "/api/test/**",
                        "/actuator/health/**",
                        "/actuator/info",
                        "/error"
                    ).permitAll()
                    .anyRequest().authenticated()
            }
            .exceptionHandling { exception ->
                exception.accessDeniedHandler { _, response, _ ->
                    response.status = 403
                    response.contentType = MediaType.APPLICATION_JSON_VALUE
                    objectMapper.writeValue(response.writer, ApiResponse.error<Any>(403, "Access is not available"))
                }
                exception.authenticationEntryPoint { _, response, _ ->
                    response.status = 401
                    response.contentType = MediaType.APPLICATION_JSON_VALUE
                    objectMapper.writeValue(response.writer, ApiResponse.error<Any>(401, "Authentication is required"))
                }
            }
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
            .addFilterBefore(prometheusScrapeAuthenticationFilter, FoundationJwtAuthenticationFilter::class.java)
            .addFilterBefore(developerAgentAuthenticationFilter, FoundationJwtAuthenticationFilter::class.java)

        return http.build()
    }

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource {
        val configuration = CorsConfiguration().apply {
            allowedOrigins = webCorsProperties.allowedOrigins
                .map(String::trim)
                .filter(String::isNotEmpty)
            allowedMethods = listOf(
                HttpMethod.GET.name(),
                HttpMethod.POST.name(),
                HttpMethod.PUT.name(),
                HttpMethod.PATCH.name(),
                HttpMethod.DELETE.name(),
                HttpMethod.OPTIONS.name()
            )
            allowedHeaders = listOf(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE,
                com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService.TICKET_HEADER)
            allowCredentials = true
            maxAge = 3600
        }
        return UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/api/**", configuration)
        }
    }
}
