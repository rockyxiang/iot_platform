package com.iot.platform.admin.interfaces;

import com.iot.platform.admin.domain.rbac.PermissionDeniedException;
import com.iot.platform.admin.interfaces.dto.ApiResponses;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.NoSuchElementException;

/**
 * 统一领域异常映射为标准 HTTP 响应
 */
@RestControllerAdvice(basePackages = "com.iot.platform.admin.interfaces")
public class GlobalExceptionHandler {

    @ExceptionHandler(PermissionDeniedException.class)
    public ResponseEntity<ApiResponses.ApiErrorResponse> handleForbidden(PermissionDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponses.ApiErrorResponse.fail(e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponses.ApiErrorResponse> handleBadRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(ApiResponses.ApiErrorResponse.fail(e.getMessage()));
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ApiResponses.ApiErrorResponse> handleNotFound(NoSuchElementException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponses.ApiErrorResponse.fail(e.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiResponses.ApiErrorResponse> handleGatewayTimeout(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(ApiResponses.ApiErrorResponse.fail(e.getMessage()));
    }
}
