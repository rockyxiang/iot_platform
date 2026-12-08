package com.iot.platform.admin.interfaces;

import com.iot.platform.admin.application.RbacApplicationService;
import com.iot.platform.admin.domain.rbac.Role;
import com.iot.platform.admin.domain.rbac.TenantMember;
import com.iot.platform.admin.interfaces.dto.ApiRequests;
import com.iot.platform.admin.interfaces.dto.ApiResponses;
import com.iot.platform.tenant.TenantContext;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * RBAC 角色权限与租户成员管理 REST 适配器
 */
@RestController
@RequestMapping("/api/v1/rbac")
public class RbacController {

    private final RbacApplicationService rbacAppService;

    public RbacController(RbacApplicationService rbacAppService) {
        this.rbacAppService = rbacAppService;
    }

    @GetMapping("/roles")
    public List<Role> listRoles() {
        return rbacAppService.listRoles();
    }

    @PostMapping("/roles")
    public ApiResponses.RoleActionResponse upsertRole(@RequestBody ApiRequests.UpsertRoleRequest req) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "rbac:manage");
        Role saved = rbacAppService.upsertRole(req.roleKey(), req.name(), req.description(), req.permissions());
        return new ApiResponses.RoleActionResponse(true, saved.roleKey());
    }

    @DeleteMapping("/roles/{roleKey}")
    public ApiResponses.RoleActionResponse deleteRole(@PathVariable String roleKey) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "rbac:manage");
        boolean deleted = rbacAppService.deleteCustomRole(roleKey);
        return new ApiResponses.RoleActionResponse(deleted, roleKey);
    }

    @GetMapping("/members")
    public List<TenantMember> listMembers() {
        return rbacAppService.listMembers(TenantContext.tenantId());
    }

    @PostMapping("/members")
    public ApiResponses.MemberActionResponse addMember(@RequestBody ApiRequests.AddMemberRequest req) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "rbac:manage");
        TenantMember created = rbacAppService.addMember(
                TenantContext.tenantId(), req.name(), req.account(), req.roleKey(), req.projectScope()
        );
        return new ApiResponses.MemberActionResponse(true, created.userId());
    }

    @PatchMapping("/members/{userId}/status")
    public ApiResponses.MemberActionResponse updateMemberStatus(
            @PathVariable String userId,
            @RequestBody ApiRequests.UpdateMemberStatusRequest req
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "rbac:manage");
        boolean updated = rbacAppService.updateMemberEnabled(TenantContext.tenantId(), userId, req.enabled());
        return new ApiResponses.MemberActionResponse(updated, userId);
    }

    @DeleteMapping("/members/{userId}")
    public ApiResponses.MemberActionResponse deleteMember(@PathVariable String userId) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "rbac:manage");
        boolean deleted = rbacAppService.deleteMember(TenantContext.tenantId(), userId);
        return new ApiResponses.MemberActionResponse(deleted, userId);
    }
}
