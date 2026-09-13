package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.common.config.WebCorsProperties
import com.boardbuddy.boardbuddyserver.common.config.PrometheusScrapeAuthenticationFilter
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
@EnableConfigurationProperties(FoundationAuthProperties::class, WebCorsProperties::class)
class FoundationSecurityConfig(
    private val jwtAuthenticationFilter: FoundationJwtAuthenticationFilter,
    private val prometheusScrapeAuthenticationFilter: PrometheusScrapeAuthenticationFilter,
    private val objectMapper: ObjectMapper,
    private val webCorsProperties: WebCorsProperties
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
                auth
                    .requestMatchers(PrometheusScrapeAuthenticationFilter.PROMETHEUS_PATH)
                    .hasAuthority(PrometheusScrapeAuthenticationFilter.METRICS_AUTHORITY)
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
                exception.authenticationEntryPoint { _, response, _ ->
                    response.status = 401
                    response.contentType = MediaType.APPLICATION_JSON_VALUE
                    objectMapper.writeValue(response.writer, ApiResponse.error<Any>(401, "Authentication is required"))
                }
            }
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
            .addFilterBefore(prometheusScrapeAuthenticationFilter, FoundationJwtAuthenticationFilter::class.java)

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
            allowedHeaders = listOf(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE)
            allowCredentials = true
            maxAge = 3600
        }
        return UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/api/**", configuration)
        }
    }
}
