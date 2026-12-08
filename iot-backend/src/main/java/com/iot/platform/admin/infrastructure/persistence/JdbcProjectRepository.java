package com.iot.platform.admin.infrastructure.persistence;

import com.iot.platform.admin.domain.project.Project;
import com.iot.platform.admin.domain.project.ProjectRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

@Repository
public class JdbcProjectRepository implements ProjectRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcProjectRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Project> findByTenant(String tenantId) {
        return jdbcTemplate.query(
                "SELECT project_id, tenant_id, name, description, created_at FROM iot_projects WHERE tenant_id = ? ORDER BY created_at DESC",
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new Project(
                            rs.getString("project_id"),
                            rs.getString("tenant_id"),
                            rs.getString("name"),
                            rs.getString("description"),
                            ts != null ? ts.toInstant() : null
                    );
                },
                tenantId
        );
    }

    @Override
    public void save(Project project) {
        jdbcTemplate.update(
                "INSERT INTO iot_projects (project_id, tenant_id, name, description) VALUES (?, ?, ?, ?)",
                project.projectId(), project.tenantId(), project.name(), project.description()
        );
    }
}
