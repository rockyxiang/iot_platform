package com.iot.platform.admin.interfaces;

import com.iot.platform.admin.application.ProjectApplicationService;
import com.iot.platform.admin.application.RbacApplicationService;
import com.iot.platform.admin.domain.project.Project;
import com.iot.platform.admin.interfaces.dto.ApiRequests;
import com.iot.platform.admin.interfaces.dto.ApiResponses;
import com.iot.platform.tenant.TenantContext;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 项目空间 REST 适配器
 */
@RestController
@RequestMapping("/api/v1/projects")
public class ProjectController {

    private final ProjectApplicationService projectAppService;
    private final RbacApplicationService rbacAppService;

    public ProjectController(
            ProjectApplicationService projectAppService,
            RbacApplicationService rbacAppService
    ) {
        this.projectAppService = projectAppService;
        this.rbacAppService = rbacAppService;
    }

    @GetMapping
    public List<Project> listProjects() {
        return projectAppService.listByTenant(TenantContext.tenantId());
    }

    @PostMapping
    public ApiResponses.ProjectActionResponse createProject(@RequestBody ApiRequests.CreateProjectRequest req) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "project:manage");
        Project created = projectAppService.create(
                TenantContext.tenantId(), req.projectId(), req.name(), req.description()
        );
        return new ApiResponses.ProjectActionResponse(true, created.projectId());
    }
}
