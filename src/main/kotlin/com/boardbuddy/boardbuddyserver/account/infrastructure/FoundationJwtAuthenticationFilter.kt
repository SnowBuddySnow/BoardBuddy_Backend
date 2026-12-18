package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.common.exception.JwtTokenExpiredException
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper
import java.io.IOException

@Component
class FoundationJwtAuthenticationFilter(
    private val jwtService: FoundationJwtService,
    private val accountRepository: AccountRepository,
    private val objectMapper: ObjectMapper
) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI
        return path.startsWith("/api/auth/") ||
            (request.method == "POST" && path == "/api/public/crew-invitations/preview") ||
            (request.method == "POST" && path == "/api/accounts/school-email-verifications/activate") ||
            // Public release policy: a stale token on the app must never hide a forced update.
            (request.method == "GET" && path == "/api/app-config") ||
            path.startsWith("/api/test/") ||
            path.startsWith("/actuator/") ||
            path == "/error"
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        if (SecurityContextHolder.getContext().authentication?.principal is com.boardbuddy.boardbuddyserver.developer.application.DeveloperAgentPrincipal) {
            filterChain.doFilter(request, response)
            return
        }
        val token = extractToken(request)
        if (token == null) {
            filterChain.doFilter(request, response)
            return
        }

        try {
            if (!jwtService.isAccessToken(token)) {
                writeUnauthorized(response, "Access token is required")
                return
            }
            val accountId = jwtService.getAccountId(token)
            val account = accountRepository.findById(accountId).orElse(null)
            if (account == null ||
                account.status == AccountStatus.DELETED ||
                account.status == AccountStatus.SUSPENDED
            ) {
                writeUnauthorized(response, "Authenticated account not found")
                return
            }
            val authentication = UsernamePasswordAuthenticationToken(
                accountId,
                null,
                listOf(SimpleGrantedAuthority("ROLE_USER"))
            )
            SecurityContextHolder.getContext().authentication = authentication
            filterChain.doFilter(request, response)
        } catch (ex: JwtTokenExpiredException) {
            writeUnauthorized(response, "Expired JWT token")
        } catch (ex: IllegalArgumentException) {
            writeUnauthorized(response, "Invalid JWT token")
        }
    }

    private fun extractToken(request: HttpServletRequest): String? {
        val authorization = request.getHeader("Authorization")
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null
        }
        return authorization.substring(7)
    }

    @Throws(IOException::class)
    private fun writeUnauthorized(response: HttpServletResponse, message: String) {
        SecurityContextHolder.clearContext()
        response.status = HttpServletResponse.SC_UNAUTHORIZED
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        objectMapper.writeValue(response.writer, ApiResponse.error<Any>(401, message))
    }
}
