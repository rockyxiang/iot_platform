package com.iot.platform.admin.application;

import com.iot.platform.admin.domain.project.Project;
import com.iot.platform.admin.domain.project.ProjectRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 项目空间应用服务
 */
@Service
public class ProjectApplicationService {

    private final ProjectRepository projectRepository;

    public ProjectApplicationService(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    public List<Project> listByTenant(String tenantId) {
        return projectRepository.findByTenant(tenantId);
    }

    public Project create(String tenantId, String projectId, String name, String description) {
        Project project = Project.create(tenantId, projectId, name, description);
        projectRepository.save(project);
        return project;
    }
}
