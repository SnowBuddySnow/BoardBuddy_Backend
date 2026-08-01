package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.common.exception.JwtTokenExpiredException;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;

@Component
@RequiredArgsConstructor
public class FoundationJwtAuthenticationFilter extends OncePerRequestFilter {

    private final FoundationJwtService jwtService;
    private final AccountRepository accountRepository;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/api/auth/")
                || path.startsWith("/api/test/")
                || path.startsWith("/actuator/")
                || path.equals("/api/accounts/social")
                || path.equals("/error");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {
        String token = extractToken(request);
        if (token == null) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            if (!jwtService.isAccessToken(token)) {
                writeUnauthorized(response, "Access token is required");
                return;
            }
            Long accountId = jwtService.getAccountId(token);
            Account account = accountRepository.findById(accountId).orElse(null);
            if (account == null
                    || account.getStatus() == AccountStatus.DELETED
                    || account.getStatus() == AccountStatus.SUSPENDED) {
                writeUnauthorized(response, "Authenticated account not found");
                return;
            }
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    accountId,
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_USER"))
            );
            SecurityContextHolder.getContext().setAuthentication(authentication);
            filterChain.doFilter(request, response);
        } catch (JwtTokenExpiredException ex) {
            writeUnauthorized(response, "Expired JWT token");
        } catch (IllegalArgumentException ex) {
            writeUnauthorized(response, "Invalid JWT token");
        }
    }

    private String extractToken(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        return authorization.substring(7);
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        SecurityContextHolder.clearContext();
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiResponse.error(401, message));
    }
}
