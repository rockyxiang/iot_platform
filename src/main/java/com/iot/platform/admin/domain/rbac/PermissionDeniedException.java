package com.iot.platform.admin.domain.rbac;

/**
 * 领域权限不足异常（接口层统一映射为 HTTP 403 Forbidden）
 */
public class PermissionDeniedException extends RuntimeException {

    public PermissionDeniedException(String message) {
        super(message);
    }
}
