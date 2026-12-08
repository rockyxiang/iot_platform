package com.iot.platform.admin.domain.project;

import java.util.List;

/**
 * 项目空间仓储端口
 */
public interface ProjectRepository {

    List<Project> findByTenant(String tenantId);

    void save(Project project);
}
