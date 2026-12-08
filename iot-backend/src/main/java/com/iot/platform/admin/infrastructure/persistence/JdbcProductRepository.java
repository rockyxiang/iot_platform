package com.iot.platform.admin.infrastructure.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iot.platform.admin.domain.product.Product;
import com.iot.platform.admin.domain.product.ProductRepository;
import com.iot.platform.admin.domain.product.ProductSummary;
import com.iot.platform.admin.domain.product.TslVersionSummary;
import com.iot.platform.thing.model.ThingModel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;

@Repository
public class JdbcProductRepository implements ProductRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcProductRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<ProductSummary> findByTenant(String tenantId) {
        return jdbcTemplate.query("""
                SELECT product_key, tenant_id, name, node_type, thing_model::text AS thing_model, description, created_at
                FROM iot_products
                WHERE tenant_id = ?
                ORDER BY created_at DESC
                """,
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new ProductSummary(
                            rs.getString("product_key"),
                            rs.getString("tenant_id"),
                            rs.getString("name"),
                            rs.getString("node_type"),
                            parseJson(rs.getString("thing_model")),
                            rs.getString("description"),
                            ts != null ? ts.toInstant() : null
                    );
                },
                tenantId
        );
    }

    @Override
    @Transactional
    public void save(Product product) {
        String tslJson = toJson(product.thingModel());
        jdbcTemplate.update("""
                INSERT INTO iot_products (product_key, tenant_id, name, node_type, thing_model, description)
                VALUES (?, ?, ?, ?, ?::jsonb, ?)
                """,
                product.productKey(), product.tenantId(), product.name(),
                product.nodeType(), tslJson, product.description()
        );
        String initVersion = (product.thingModel().version() != null && !product.thingModel().version().isBlank())
                ? product.thingModel().version().trim()
                : "1.0";
        jdbcTemplate.update("""
                INSERT INTO iot_product_tsl_versions (
                    tenant_id, product_key, version, thing_model, release_notes, published_by, is_current
                ) VALUES (?, ?, ?, ?::jsonb, '初始物模型版本', 'system', TRUE)
                ON CONFLICT (tenant_id, product_key, version) DO NOTHING
                """,
                product.tenantId(), product.productKey(), initVersion, tslJson
        );
    }

    @Override
    public boolean updateInfo(String tenantId, String productKey, String name, String nodeType, String description) {
        int updated = jdbcTemplate.update("""
                UPDATE iot_products
                SET name = ?, node_type = ?, description = ?, updated_at = NOW()
                WHERE tenant_id = ? AND product_key = ?
                """, name, nodeType, description, tenantId, productKey);
        return updated > 0;
    }

    @Override
    public boolean updateThingModel(String tenantId, String productKey, ThingModel thingModel) {
        int updated = jdbcTemplate.update("""
                UPDATE iot_products
                SET thing_model = ?::jsonb, updated_at = NOW()
                WHERE tenant_id = ? AND product_key = ?
                """, toJson(thingModel), tenantId, productKey);
        return updated > 0;
    }

    @Override
    public List<TslVersionSummary> findTslVersions(String tenantId, String productKey) {
        return jdbcTemplate.query("""
                SELECT version_id, product_key, version, status, release_notes, published_by,
                       is_current, thing_model::text AS thing_model, created_at
                FROM iot_product_tsl_versions
                WHERE tenant_id = ? AND product_key = ?
                ORDER BY created_at DESC, version_id DESC
                """,
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new TslVersionSummary(
                            rs.getLong("version_id"),
                            rs.getString("product_key"),
                            rs.getString("version"),
                            rs.getString("status"),
                            rs.getString("release_notes"),
                            rs.getString("published_by"),
                            rs.getBoolean("is_current"),
                            parseJson(rs.getString("thing_model")),
                            ts != null ? ts.toInstant() : null
                    );
                },
                tenantId, productKey
        );
    }

    @Override
    public boolean existsTslVersion(String tenantId, String productKey, String version) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM iot_product_tsl_versions
                WHERE tenant_id = ? AND product_key = ? AND version = ?
                """, Integer.class, tenantId, productKey, version);
        return count != null && count > 0;
    }

    @Override
    @Transactional
    public boolean publishTslVersion(
            String tenantId,
            String productKey,
            String version,
            ThingModel thingModel,
            String releaseNotes,
            String publishedBy
    ) {
        String tslJson = toJson(thingModel);
        int updated = jdbcTemplate.update("""
                UPDATE iot_products
                SET thing_model = ?::jsonb, updated_at = NOW()
                WHERE tenant_id = ? AND product_key = ?
                """, tslJson, tenantId, productKey);
        if (updated == 0) {
            return false;
        }
        jdbcTemplate.update("""
                UPDATE iot_product_tsl_versions
                SET is_current = FALSE
                WHERE tenant_id = ? AND product_key = ? AND is_current = TRUE
                """, tenantId, productKey);
        jdbcTemplate.update("""
                INSERT INTO iot_product_tsl_versions (
                    tenant_id, product_key, version, thing_model, release_notes, published_by, is_current
                ) VALUES (?, ?, ?, ?::jsonb, ?, ?, TRUE)
                """, tenantId, productKey, version, tslJson, releaseNotes, publishedBy);
        return true;
    }

    @Override
    @Transactional
    public boolean rollbackTslVersion(String tenantId, String productKey, String targetVersion) {
        record TargetRow(String snapshotJson, String status) {}
        List<TargetRow> rows = jdbcTemplate.query("""
                SELECT thing_model::text AS snapshot_json, status
                FROM iot_product_tsl_versions
                WHERE tenant_id = ? AND product_key = ? AND version = ?
                """, (rs, rowNum) -> new TargetRow(rs.getString("snapshot_json"), rs.getString("status")),
                tenantId, productKey, targetVersion);
        if (rows.isEmpty()) {
            return false;
        }
        TargetRow target = rows.get(0);
        if ("DEPRECATED".equalsIgnoreCase(target.status())) {
            throw new IllegalArgumentException("该物模型版本已停用，禁止回滚；如需使用请先重新启用: v" + targetVersion);
        }
        int updated = jdbcTemplate.update("""
                UPDATE iot_products
                SET thing_model = ?::jsonb, updated_at = NOW()
                WHERE tenant_id = ? AND product_key = ?
                """, target.snapshotJson(), tenantId, productKey);
        if (updated == 0) {
            return false;
        }
        jdbcTemplate.update("""
                UPDATE iot_product_tsl_versions
                SET is_current = (version = ?)
                WHERE tenant_id = ? AND product_key = ?
                """, targetVersion, tenantId, productKey);
        return true;
    }

    @Override
    @Transactional
    public boolean updateTslVersionStatus(String tenantId, String productKey, String version, String status) {
        List<Boolean> currents = jdbcTemplate.query("""
                SELECT is_current
                FROM iot_product_tsl_versions
                WHERE tenant_id = ? AND product_key = ? AND version = ?
                """, (rs, rowNum) -> rs.getBoolean("is_current"), tenantId, productKey, version);
        if (currents.isEmpty()) {
            return false;
        }
        if ("DEPRECATED".equalsIgnoreCase(status) && Boolean.TRUE.equals(currents.get(0))) {
            throw new IllegalArgumentException("当前线上生效版本不可直接停用，请先发布新版本或切换到其他版本");
        }
        int updated = jdbcTemplate.update("""
                UPDATE iot_product_tsl_versions
                SET status = ?
                WHERE tenant_id = ? AND product_key = ? AND version = ?
                """, status, tenantId, productKey, version);
        return updated > 0;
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

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalArgumentException("无法序列化物模型 JSON: " + e.getMessage(), e);
        }
    }
}
