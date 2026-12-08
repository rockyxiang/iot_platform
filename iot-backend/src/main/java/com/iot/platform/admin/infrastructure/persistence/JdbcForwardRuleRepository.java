package com.iot.platform.admin.infrastructure.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.admin.domain.rule.ForwardRule;
import com.iot.platform.admin.domain.rule.ForwardRuleRepository;
import com.iot.platform.admin.domain.rule.ForwardRuleSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

@Repository
public class JdbcForwardRuleRepository implements ForwardRuleRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcForwardRuleRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<ForwardRuleSummary> findByScope(String tenantId, String projectId) {
        StringBuilder sql = new StringBuilder("""
                SELECT rule_id, tenant_id, project_id, name, product_key, message_type, event_id,
                       target_type, target_config::text AS target_config, enabled, created_at
                FROM iot_forward_rules
                WHERE tenant_id = ?
                """);
        ArrayList<Object> args = new ArrayList<>();
        args.add(tenantId);
        if (projectId != null && !projectId.isBlank()) {
            sql.append(" AND (project_id IS NULL OR project_id = ?)");
            args.add(projectId);
        }
        sql.append(" ORDER BY created_at DESC");

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    Timestamp created = rs.getTimestamp("created_at");
                    return new ForwardRuleSummary(
                            rs.getString("rule_id"),
                            rs.getString("tenant_id"),
                            rs.getString("project_id"),
                            rs.getString("name"),
                            rs.getString("product_key"),
                            rs.getString("message_type"),
                            rs.getString("event_id"),
                            rs.getString("target_type"),
                            parseJson(rs.getString("target_config")),
                            rs.getBoolean("enabled"),
                            created != null ? created.toInstant() : null
                    );
                },
                args.toArray()
        );
    }

    @Override
    public void save(ForwardRule rule) {
        try {
            String configJson = objectMapper.writeValueAsString(rule.targetConfig());
            jdbcTemplate.update("""
                    INSERT INTO iot_forward_rules (
                        rule_id, tenant_id, project_id, name, product_key, message_type, event_id, target_type, target_config
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                    """,
                    rule.ruleId(), rule.tenantId(), rule.projectId(), rule.name(),
                    rule.productKey(), rule.messageType(), rule.eventId(), rule.targetType(), configJson
            );
        } catch (Exception e) {
            throw new IllegalArgumentException("无法保存转发规则: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean delete(String tenantId, String ruleId) {
        int deleted = jdbcTemplate.update(
                "DELETE FROM iot_forward_rules WHERE tenant_id = ? AND rule_id = ?",
                tenantId, ruleId
        );
        return deleted > 0;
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
