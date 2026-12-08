package com.iot.platform.admin.infrastructure.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.admin.domain.audit.AuditLogRepository;
import com.iot.platform.admin.domain.audit.EventLogRecord;
import com.iot.platform.admin.domain.audit.ServiceLogRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

@Repository
public class JdbcAuditLogRepository implements AuditLogRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcAuditLogRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<EventLogRecord> findEvents(
            String tenantId, String projectId, String eventId, String level, int limit
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT ts, tenant_id, project_id, product_key, device_key, event_id, event_level,
                       payload::text AS payload
                FROM iot_event_logs
                WHERE tenant_id = ?
                """);
        ArrayList<Object> args = new ArrayList<>();
        args.add(tenantId);

        if (projectId != null && !projectId.isBlank()) {
            sql.append(" AND project_id = ?");
            args.add(projectId);
        }
        if (eventId != null && !eventId.isBlank()) {
            sql.append(" AND event_id = ?");
            args.add(eventId);
        }
        if (level != null && !level.isBlank()) {
            sql.append(" AND event_level = ?");
            args.add(level);
        }
        sql.append(" ORDER BY ts DESC LIMIT ?");
        args.add(limit);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("ts");
                    return new EventLogRecord(
                            ts != null ? ts.toInstant() : null,
                            rs.getString("tenant_id"),
                            rs.getString("project_id"),
                            rs.getString("product_key"),
                            rs.getString("device_key"),
                            rs.getString("event_id"),
                            rs.getString("event_level"),
                            parseJson(rs.getString("payload"))
                    );
                },
                args.toArray()
        );
    }

    @Override
    public List<ServiceLogRecord> findServiceLogs(
            String tenantId, String projectId, String productKey, String deviceKey, int limit
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT req_id, tenant_id, project_id, product_key, device_key, service_id,
                       input_params::text AS input_params, output_result::text AS output_result,
                       status, latency_ms, created_at, replied_at
                FROM iot_service_logs
                WHERE tenant_id = ?
                """);
        ArrayList<Object> args = new ArrayList<>();
        args.add(tenantId);

        if (projectId != null && !projectId.isBlank()) {
            sql.append(" AND project_id = ?");
            args.add(projectId);
        }
        if (productKey != null && !productKey.isBlank()) {
            sql.append(" AND product_key = ?");
            args.add(productKey);
        }
        if (deviceKey != null && !deviceKey.isBlank()) {
            sql.append(" AND device_key = ?");
            args.add(deviceKey);
        }
        sql.append(" ORDER BY created_at DESC LIMIT ?");
        args.add(limit);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    Timestamp created = rs.getTimestamp("created_at");
                    Timestamp replied = rs.getTimestamp("replied_at");
                    int latency = rs.getInt("latency_ms");
                    Integer latencyVal = rs.wasNull() ? null : latency;
                    return new ServiceLogRecord(
                            rs.getString("req_id"),
                            rs.getString("tenant_id"),
                            rs.getString("project_id"),
                            rs.getString("product_key"),
                            rs.getString("device_key"),
                            rs.getString("service_id"),
                            parseJson(rs.getString("input_params")),
                            parseJson(rs.getString("output_result")),
                            rs.getString("status"),
                            latencyVal,
                            created != null ? created.toInstant() : null,
                            replied != null ? replied.toInstant() : null
                    );
                },
                args.toArray()
        );
    }

    private JsonNode parseJson(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(text);
        } catch (Exception e) {
            return null;
        }
    }
}
