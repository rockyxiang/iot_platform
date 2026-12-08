package com.iot.platform.admin.domain.audit;

import java.util.List;

/**
 * 审计与事件日志读模型仓储端口 (CQRS Read Port)
 */
public interface AuditLogRepository {

    List<EventLogRecord> findEvents(String tenantId, String projectId, String eventId, String level, int limit);

    List<ServiceLogRecord> findServiceLogs(String tenantId, String projectId, String productKey, String deviceKey, int limit);
}
