package com.iot.platform.admin.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * 控制台登录认证与 Redis Bearer Token 会话管理服务
 */
@Service
public class AuthService {

    private static final String TOKEN_PREFIX = "iot:auth:token:";
    private static final String API_KEY_PREFIX = "iot:auth:apikey:";
    private static final Duration TOKEN_TTL = Duration.ofHours(24);
    private static final Duration API_KEY_CACHE_TTL = Duration.ofMinutes(5);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public AuthService(
            JdbcTemplate jdbcTemplate,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public record AuthSession(
            String userId,
            String tenantId,
            String account,
            String name,
            String roleKey,
            String roleName,
            List<String> permissions
    ) {
    }

    public record LoginResult(String token, AuthSession user) {
    }

    public LoginResult login(String tenantId, String account, String password) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("请选择所属租户");
        }
        if (account == null || account.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("账号和密码不能为空");
        }

        List<UserAuthRow> rows = jdbcTemplate.query("""
                SELECT u.user_id, u.tenant_id, u.account, u.name, u.role_key, u.enabled, u.password_hash,
                       r.name AS role_name, r.permissions
                FROM iot_users u
                JOIN iot_roles r ON u.role_key = r.role_key
                WHERE u.tenant_id = ? AND u.account = ?
                """,
                (rs, rowNum) -> {
                    java.sql.Array arr = rs.getArray("permissions");
                    List<String> perms = arr != null ? Arrays.asList((String[]) arr.getArray()) : List.of();
                    return new UserAuthRow(
                            rs.getString("user_id"),
                            rs.getString("tenant_id"),
                            rs.getString("account"),
                            rs.getString("name"),
                            rs.getString("role_key"),
                            rs.getBoolean("enabled"),
                            rs.getString("password_hash"),
                            rs.getString("role_name"),
                            perms
                    );
                },
                tenantId.trim(), account.trim()
        );

        if (rows.isEmpty()) {
            throw new IllegalArgumentException("账号或密码错误");
        }
        UserAuthRow row = rows.get(0);
        if (!row.enabled()) {
            throw new IllegalArgumentException("该账号已被禁用，请联系租户管理员");
        }
        if (!PasswordHashUtil.matches(password, row.passwordHash())) {
            throw new IllegalArgumentException("账号或密码错误");
        }

        AuthSession session = new AuthSession(
                row.userId(),
                row.tenantId(),
                row.account(),
                row.name(),
                row.roleKey(),
                row.roleName(),
                row.permissions()
        );
        String token = generateToken();
        try {
            redisTemplate.opsForValue().set(TOKEN_PREFIX + token, objectMapper.writeValueAsString(session), TOKEN_TTL);
        } catch (Exception e) {
            throw new IllegalStateException("会话创建失败: " + e.getMessage(), e);
        }
        return new LoginResult(token, session);
    }

    public AuthSession verifyToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String json = redisTemplate.opsForValue().get(TOKEN_PREFIX + token);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, AuthSession.class);
        } catch (Exception e) {
            return null;
        }
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            redisTemplate.delete(TOKEN_PREFIX + token);
        }
    }

    /**
     * 校验上层业务系统传入的应用级 X-Api-Key（带 Redis 5 分钟缓存，避免高频查库）
     */
    public AuthSession verifyApiKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return null;
        }
        String cacheKey = API_KEY_PREFIX + apiKey.trim();
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            try {
                return objectMapper.readValue(cached, AuthSession.class);
            } catch (Exception ignored) {
            }
        }

        List<AuthSession> rows = jdbcTemplate.query("""
                SELECT k.app_key, k.tenant_id, k.name, k.role_key, r.name AS role_name, r.permissions
                FROM iot_app_keys k
                JOIN iot_roles r ON k.role_key = r.role_key
                JOIN iot_tenants t ON k.tenant_id = t.tenant_id
                WHERE k.app_key = ? AND k.enabled = TRUE AND t.status = 'ACTIVE'
                """,
                (rs, rowNum) -> {
                    java.sql.Array arr = rs.getArray("permissions");
                    List<String> perms = arr != null ? Arrays.asList((String[]) arr.getArray()) : List.of();
                    return new AuthSession(
                            "app:" + rs.getString("app_key"),
                            rs.getString("tenant_id"),
                            rs.getString("app_key"),
                            rs.getString("name"),
                            rs.getString("role_key"),
                            rs.getString("role_name"),
                            perms
                    );
                },
                apiKey.trim()
        );
        if (rows.isEmpty()) {
            return null;
        }
        AuthSession session = rows.get(0);
        try {
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(session), API_KEY_CACHE_TTL);
        } catch (Exception ignored) {
        }
        return session;
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private record UserAuthRow(
            String userId,
            String tenantId,
            String account,
            String name,
            String roleKey,
            boolean enabled,
            String passwordHash,
            String roleName,
            List<String> permissions
    ) {
    }
}
