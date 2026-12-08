package com.iot.platform.admin.application;

import com.iot.platform.admin.domain.audit.AuditLogRepository;
import com.iot.platform.admin.domain.audit.EventLogRecord;
import com.iot.platform.admin.domain.audit.ServiceLogRecord;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 审计与事件日志查询服务 (CQRS Read Service)
 */
@Service
public class AuditQueryService {

    private final AuditLogRepository auditLogRepository;

    public AuditQueryService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public List<EventLogRecord> listEvents(
            String tenantId, String projectId, String eventId, String level, int limit
    ) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return auditLogRepository.findEvents(tenantId, projectId, eventId, level, safeLimit);
    }

    public List<ServiceLogRecord> listServiceLogs(
            String tenantId, String projectId, String productKey, String deviceKey, int limit
    ) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return auditLogRepository.findServiceLogs(tenantId, projectId, productKey, deviceKey, safeLimit);
    }
}
