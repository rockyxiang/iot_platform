package com.iot.platform.tenant;

import com.iot.platform.admin.application.AuthService;
import com.iot.platform.admin.interfaces.AuthController;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 认证与多租户上下文过滤器：
 * 1. /api/v1/auth/login 与 /internal/mqtt/** 放行；
 * 2. 其他业务接口强制校验 Authorization: Bearer <token>，从 Redis 会话注入租户与角色，防止伪造 Header。
 */
@Component
public class TenantContextFilter extends OncePerRequestFilter {

    private final AuthService authService;

    public TenantContextFilter(AuthService authService) {
        this.authService = authService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/internal/mqtt/")
                || path.equals("/error")
                || path.equals("/api/v1/auth/login");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String token = AuthController.extractBearerToken(request);
        AuthService.AuthSession session = (token != null && !token.isBlank())
                ? authService.verifyToken(token)
                : authService.verifyApiKey(request.getHeader("X-Api-Key"));
        if (session == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"ok\":false,\"err\":\"unauthorized\",\"msg\":\"请先登录或提供有效的 X-Api-Key\"}");
            return;
        }

        String projectId = request.getHeader(TenantContext.HEADER_PROJECT_ID);
        try {
            TenantContext.set(session.tenantId(), projectId, session.roleKey());
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }
}
