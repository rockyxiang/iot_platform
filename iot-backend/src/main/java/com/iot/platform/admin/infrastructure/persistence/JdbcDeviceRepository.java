package com.iot.platform.admin.infrastructure.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.admin.domain.common.PageResult;
import com.iot.platform.admin.domain.device.Device;
import com.iot.platform.admin.domain.device.DeviceRepository;
import com.iot.platform.admin.domain.device.DeviceSummary;
import com.iot.platform.admin.domain.device.SubDeviceSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

@Repository
public class JdbcDeviceRepository implements DeviceRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcDeviceRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public PageResult<DeviceSummary> findPage(
            String tenantId,
            String projectId,
            String productKey,
            String keyword,
            Boolean online,
            int page,
            int pageSize
    ) {
        StringBuilder where = new StringBuilder(" WHERE tenant_id = ?");
        ArrayList<Object> args = new ArrayList<>();
        args.add(tenantId);

        if (projectId != null && !projectId.isBlank()) {
            where.append(" AND project_id = ?");
            args.add(projectId.trim());
        }
        if (productKey != null && !productKey.isBlank()) {
            where.append(" AND product_key = ?");
            args.add(productKey.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (device_key ILIKE ? OR name ILIKE ? OR device_id ILIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (online != null) {
            where.append(" AND online_status = ?");
            args.add(online);
        }

        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM iot_devices" + where,
                Long.class,
                args.toArray()
        );
        long safeTotal = total != null ? total : 0L;

        int offset = (page - 1) * pageSize;
        ArrayList<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add(offset);

        String dataSql = """
                SELECT device_id, tenant_id, project_id, product_key, device_key, parent_device_id,
                       name, enabled, online_status, last_seen_at,
                       shadow_reported::text AS shadow_reported, tags::text AS tags
                FROM iot_devices
                """ + where + " ORDER BY created_at DESC LIMIT ? OFFSET ?";

        List<DeviceSummary> items = jdbcTemplate.query(dataSql, deviceSummaryRowMapper(), pageArgs.toArray());
        return new PageResult<>(items, safeTotal, page, pageSize);
    }

    @Override
    public List<DeviceSummary> findGateways(String tenantId) {
        return jdbcTemplate.query("""
                SELECT d.device_id, d.tenant_id, d.project_id, d.product_key, d.device_key, d.parent_device_id,
                       d.name, d.enabled, d.online_status, d.last_seen_at,
                       d.shadow_reported::text AS shadow_reported, d.tags::text AS tags
                FROM iot_devices d
                JOIN iot_products p ON d.product_key = p.product_key
                WHERE d.tenant_id = ? AND p.node_type = 'GATEWAY' AND d.enabled = TRUE
                ORDER BY d.created_at DESC
                """, deviceSummaryRowMapper(), tenantId);
    }

    @Override
    public List<SubDeviceSummary> findSubDevices(String tenantId, String gatewayDeviceId) {
        return jdbcTemplate.query("""
                SELECT device_id, project_id, product_key, device_key, name, online_status, last_seen_at,
                       shadow_reported::text AS shadow_reported
                FROM iot_devices
                WHERE tenant_id = ? AND parent_device_id = ?
                ORDER BY created_at DESC
                """,
                (rs, rowNum) -> {
                    Timestamp lastSeen = rs.getTimestamp("last_seen_at");
                    return new SubDeviceSummary(
                            rs.getString("device_id"),
                            rs.getString("project_id"),
                            rs.getString("product_key"),
                            rs.getString("device_key"),
                            rs.getString("name"),
                            rs.getBoolean("online_status"),
                            lastSeen != null ? lastSeen.toInstant() : null,
                            parseJson(rs.getString("shadow_reported"))
                    );
                },
                tenantId, gatewayDeviceId
        );
    }

    @Override
    public DeviceSummary findOne(String tenantId, String productKey, String deviceKey) {
        List<DeviceSummary> list = jdbcTemplate.query("""
                SELECT device_id, tenant_id, project_id, product_key, device_key, parent_device_id,
                       name, enabled, online_status, last_seen_at,
                       shadow_reported::text AS shadow_reported, tags::text AS tags
                FROM iot_devices
                WHERE tenant_id = ? AND product_key = ? AND device_key = ?
                """, deviceSummaryRowMapper(), tenantId, productKey, deviceKey);
        return list.isEmpty() ? null : list.get(0);
    }

    @Override
    public void save(Device device) {
        jdbcTemplate.update("""
                INSERT INTO iot_devices (
                    device_id, tenant_id, project_id, product_key, device_key, parent_device_id, name, device_secret
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                device.deviceId(), device.tenantId(), device.projectId(),
                device.productKey(), device.deviceKey(), device.parentDeviceId(),
                device.name(), device.deviceSecret()
        );
    }

    @Override
    public boolean update(
            String tenantId,
            String productKey,
            String deviceKey,
            String projectId,
            String name,
            String parentDeviceId,
            String deviceSecret,
            Boolean enabled
    ) {
        boolean updateSecret = deviceSecret != null && !deviceSecret.isBlank();
        int updated;
        if (updateSecret) {
            updated = jdbcTemplate.update("""
                    UPDATE iot_devices
                    SET project_id = COALESCE(?, project_id),
                        name = COALESCE(?, name),
                        parent_device_id = ?,
                        device_secret = ?,
                        enabled = COALESCE(?, enabled),
                        updated_at = NOW()
                    WHERE tenant_id = ? AND product_key = ? AND device_key = ?
                    """, projectId, name, parentDeviceId, deviceSecret.trim(), enabled, tenantId, productKey, deviceKey);
        } else {
            updated = jdbcTemplate.update("""
                    UPDATE iot_devices
                    SET project_id = COALESCE(?, project_id),
                        name = COALESCE(?, name),
                        parent_device_id = ?,
                        enabled = COALESCE(?, enabled),
                        updated_at = NOW()
                    WHERE tenant_id = ? AND product_key = ? AND device_key = ?
                    """, projectId, name, parentDeviceId, enabled, tenantId, productKey, deviceKey);
        }
        return updated > 0;
    }

    @Override
    public boolean delete(String tenantId, String productKey, String deviceKey) {
        String deviceId = productKey + ":" + deviceKey;
        jdbcTemplate.update(
                "UPDATE iot_devices SET parent_device_id = NULL WHERE tenant_id = ? AND parent_device_id = ?",
                tenantId, deviceId
        );
        int deleted = jdbcTemplate.update(
                "DELETE FROM iot_devices WHERE tenant_id = ? AND product_key = ? AND device_key = ?",
                tenantId, productKey, deviceKey
        );
        return deleted > 0;
    }

    private RowMapper<DeviceSummary> deviceSummaryRowMapper() {
        return (rs, rowNum) -> {
            Timestamp lastSeen = rs.getTimestamp("last_seen_at");
            return new DeviceSummary(
                    rs.getString("device_id"),
                    rs.getString("tenant_id"),
                    rs.getString("project_id"),
                    rs.getString("product_key"),
                    rs.getString("device_key"),
                    rs.getString("parent_device_id"),
                    rs.getString("name"),
                    rs.getBoolean("enabled"),
                    rs.getBoolean("online_status"),
                    lastSeen != null ? lastSeen.toInstant() : null,
                    parseJson(rs.getString("shadow_reported")),
                    parseJson(rs.getString("tags"))
            );
        };
    }

    private JsonNode parseJson(String text) {
        if (text == null || text.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(text);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }
}
