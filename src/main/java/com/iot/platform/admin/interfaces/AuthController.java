package com.iot.platform.admin.interfaces;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.iot.platform.admin.application.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 控制台登录与会话认证 REST 控制器
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record LoginRequest(
            @JsonProperty("tenant_id") String tenantId,
            String account,
            String password
    ) {
    }

    public record UserInfoResponse(
            @JsonProperty("user_id") String userId,
            @JsonProperty("tenant_id") String tenantId,
            String account,
            String name,
            @JsonProperty("role_key") String roleKey,
            @JsonProperty("role_name") String roleName,
            List<String> permissions
    ) {
        static UserInfoResponse from(AuthService.AuthSession s) {
            return new UserInfoResponse(
                    s.userId(), s.tenantId(), s.account(), s.name(),
                    s.roleKey(), s.roleName(), s.permissions()
            );
        }
    }

    public record LoginResponse(
            boolean ok,
            String token,
            UserInfoResponse user
    ) {
    }

    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest req) {
        AuthService.LoginResult res = authService.login(req.tenantId(), req.account(), req.password());
        return new LoginResponse(true, res.token(), UserInfoResponse.from(res.user()));
    }

    @GetMapping("/me")
    public UserInfoResponse me(HttpServletRequest request) {
        String token = extractBearerToken(request);
        AuthService.AuthSession session = authService.verifyToken(token);
        if (session == null) {
            throw new IllegalArgumentException("未登录或会话已过期");
        }
        return UserInfoResponse.from(session);
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        authService.logout(extractBearerToken(request));
        return Map.of("ok", true);
    }

    public static String extractBearerToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7).trim();
        }
        return null;
    }
}
