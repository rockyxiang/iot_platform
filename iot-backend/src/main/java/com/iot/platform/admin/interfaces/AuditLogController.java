package com.iot.platform.admin.interfaces;

import com.iot.platform.admin.application.AuditQueryService;
import com.iot.platform.admin.domain.audit.EventLogRecord;
import com.iot.platform.admin.domain.audit.ServiceLogRecord;
import com.iot.platform.tenant.TenantContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 事件与指令审计 REST 适配器
 */
@RestController
@RequestMapping("/api/v1")
public class AuditLogController {

    private final AuditQueryService auditQueryService;

    public AuditLogController(AuditQueryService auditQueryService) {
        this.auditQueryService = auditQueryService;
    }

    @GetMapping("/events")
    public List<EventLogRecord> listRecentEvents(
            @RequestParam(required = false) String eventId,
            @RequestParam(required = false) String level,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return auditQueryService.listEvents(
                TenantContext.tenantId(), TenantContext.projectId(), eventId, level, limit
        );
    }

    @GetMapping("/service-logs")
    public List<ServiceLogRecord> listServiceLogs(
            @RequestParam(required = false) String productKey,
            @RequestParam(required = false) String deviceKey,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return auditQueryService.listServiceLogs(
                TenantContext.tenantId(), TenantContext.projectId(), productKey, deviceKey, limit
        );
    }
}
