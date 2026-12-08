package com.iot.platform.admin.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * 轻量级加盐 SHA-256 密码哈希工具（格式: sha256:<salt>:<hex>）
 */
public final class PasswordHashUtil {

    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordHashUtil() {
    }

    public static String hash(String rawPassword) {
        byte[] saltBytes = new byte[12];
        RANDOM.nextBytes(saltBytes);
        String salt = HexFormat.of().formatHex(saltBytes);
        return "sha256:" + salt + ":" + sha256Hex(salt + ":" + rawPassword);
    }

    public static boolean matches(String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null || !storedHash.startsWith("sha256:")) {
            return false;
        }
        String[] parts = storedHash.split(":", 3);
        if (parts.length != 3) {
            return false;
        }
        String expected = sha256Hex(parts[1] + ":" + rawPassword);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                parts[2].getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
