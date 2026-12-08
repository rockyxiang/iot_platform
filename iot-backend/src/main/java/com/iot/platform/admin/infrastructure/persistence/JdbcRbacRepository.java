package com.iot.platform.admin.infrastructure.persistence;

import com.iot.platform.admin.domain.rbac.RbacRepository;
import com.iot.platform.admin.domain.rbac.Role;
import com.iot.platform.admin.domain.rbac.TenantMember;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcRbacRepository implements RbacRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcRbacRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Role> findAllRoles() {
        return jdbcTemplate.query("""
                SELECT role_key, name, description, permissions, builtin
                FROM iot_roles
                ORDER BY builtin DESC, created_at ASC
                """,
                (rs, rowNum) -> new Role(
                        rs.getString("role_key"),
                        rs.getString("name"),
                        rs.getString("description"),
                        readStringArray(rs.getArray("permissions")),
                        rs.getBoolean("builtin")
                )
        );
    }

    @Override
    public Optional<Role> findRoleByKey(String roleKey) {
        List<Role> list = jdbcTemplate.query("""
                SELECT role_key, name, description, permissions, builtin
                FROM iot_roles
                WHERE role_key = ?
                """,
                (rs, rowNum) -> new Role(
                        rs.getString("role_key"),
                        rs.getString("name"),
                        rs.getString("description"),
                        readStringArray(rs.getArray("permissions")),
                        rs.getBoolean("builtin")
                ),
                roleKey
        );
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    @Override
    public void upsertRole(Role role) {
        String[] permsArray = role.permissions().toArray(new String[0]);
        jdbcTemplate.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO iot_roles (role_key, name, description, permissions, builtin)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (role_key) DO UPDATE
                    SET name = EXCLUDED.name,
                        description = EXCLUDED.description,
                        permissions = EXCLUDED.permissions
                    """);
            ps.setString(1, role.roleKey());
            ps.setString(2, role.name());
            ps.setString(3, role.description());
            ps.setArray(4, con.createArrayOf("text", permsArray));
            ps.setBoolean(5, role.builtin());
            return ps;
        });
    }

    @Override
    public boolean deleteCustomRole(String roleKey) {
        int deleted = jdbcTemplate.update(
                "DELETE FROM iot_roles WHERE role_key = ? AND builtin = FALSE",
                roleKey
        );
        return deleted > 0;
    }

    @Override
    public List<TenantMember> findMembersByTenant(String tenantId) {
        return jdbcTemplate.query("""
                SELECT user_id, tenant_id, name, account, role_key, project_scope, enabled, created_at
                FROM iot_users
                WHERE tenant_id = ?
                ORDER BY created_at DESC
                """,
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new TenantMember(
                            rs.getString("user_id"),
                            rs.getString("tenant_id"),
                            rs.getString("name"),
                            rs.getString("account"),
                            rs.getString("role_key"),
                            rs.getString("project_scope"),
                            rs.getBoolean("enabled"),
                            ts != null ? ts.toInstant() : null
                    );
                },
                tenantId
        );
    }

    @Override
    public void saveMember(TenantMember member) {
        jdbcTemplate.update("""
                INSERT INTO iot_users (user_id, tenant_id, name, account, role_key, project_scope, enabled)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                member.userId(), member.tenantId(), member.name(), member.account(),
                member.roleKey(), member.projectScope(), member.enabled()
        );
    }

    @Override
    public boolean updateMemberEnabled(String tenantId, String userId, boolean enabled) {
        int updated = jdbcTemplate.update(
                "UPDATE iot_users SET enabled = ? WHERE tenant_id = ? AND user_id = ?",
                enabled, tenantId, userId
        );
        return updated > 0;
    }

    @Override
    public boolean deleteMember(String tenantId, String userId) {
        int deleted = jdbcTemplate.update(
                "DELETE FROM iot_users WHERE tenant_id = ? AND user_id = ?",
                tenantId, userId
        );
        return deleted > 0;
    }

    private List<String> readStringArray(Array sqlArray) throws SQLException {
        if (sqlArray == null) {
            return List.of();
        }
        Object arr = sqlArray.getArray();
        if (arr instanceof String[] strs) {
            return Arrays.asList(strs);
        }
        return List.of();
    }
}
