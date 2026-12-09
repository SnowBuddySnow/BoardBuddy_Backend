package com.boardbuddy.boardbuddyserver.developer.infrastructure

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperAccessService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper

@Component
class DeveloperAgentAuthenticationFilter(private val access: DeveloperAccessService, private val mapper: ObjectMapper) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val authorization = request.getHeader("Authorization")
        if (authorization?.startsWith("Bearer bbops_") != true) { chain.doFilter(request, response); return }
        // An agent credential is never a user session and cannot reach legacy admin/auth APIs.
        val path = request.servletPath.ifEmpty { request.requestURI.removePrefix(request.contextPath) }
        val principal = if (path.startsWith("/api/developer/operations/")) access.authenticate(authorization.substring(7)) else null
        if (principal == null) {
            SecurityContextHolder.clearContext()
            response.status = 401
            response.contentType = MediaType.APPLICATION_JSON_VALUE
            mapper.writeValue(response.writer, ApiResponse.error<Any>(401, "Valid developer agent grant required"))
            return
        }
        SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken(
            principal, null, listOf(SimpleGrantedAuthority("DEVELOPER_AGENT")))
        chain.doFilter(request, response)
    }
}

@Configuration
class DeveloperAgentFilterRegistration {
    // Register only in Spring Security, before JWT parsing, never as a second servlet filter.
    @Bean
    fun disableDeveloperAgentServletRegistration(filter: DeveloperAgentAuthenticationFilter) =
        FilterRegistrationBean(filter).apply { isEnabled = false }
}
