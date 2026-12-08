package com.iot.platform.admin.application;

import com.iot.platform.admin.domain.rbac.PermissionDeniedException;
import com.iot.platform.admin.domain.rbac.RbacRepository;
import com.iot.platform.admin.domain.rbac.Role;
import com.iot.platform.admin.domain.rbac.TenantMember;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * RBAC 角色权限与租户成员管理应用服务
 */
@Service
public class RbacApplicationService {

    private final RbacRepository rbacRepository;

    public RbacApplicationService(RbacRepository rbacRepository) {
        this.rbacRepository = rbacRepository;
    }

    /**
     * 服务端权限强校验：角色不存在或缺少指定权限点时抛出 PermissionDeniedException (HTTP 403)
     */
    public void requirePermission(String roleKey, String permissionCode) {
        Role role = rbacRepository.findRoleByKey(roleKey)
                .orElseThrow(() -> new PermissionDeniedException("未知角色: " + roleKey));
        if (!role.hasPermission(permissionCode)) {
            throw new PermissionDeniedException("权限不足：角色 [" + role.name() + "] 缺少权限点 " + permissionCode);
        }
    }

    public List<Role> listRoles() {
        return rbacRepository.findAllRoles();
    }

    public Role upsertRole(String roleKey, String name, String description, List<String> permissions) {
        boolean isBuiltin = rbacRepository.findRoleByKey(roleKey).map(Role::builtin).orElse(false);
        Role role = Role.create(roleKey, name, description, permissions, isBuiltin);
        rbacRepository.upsertRole(role);
        return role;
    }

    public boolean deleteCustomRole(String roleKey) {
        return rbacRepository.deleteCustomRole(roleKey);
    }

    public List<TenantMember> listMembers(String tenantId) {
        return rbacRepository.findMembersByTenant(tenantId);
    }

    public TenantMember addMember(
            String tenantId,
            String name,
            String account,
            String roleKey,
            String projectScope
    ) {
        if (rbacRepository.findRoleByKey(roleKey).isEmpty()) {
            throw new IllegalArgumentException("role_not_found: " + roleKey);
        }
        TenantMember member = TenantMember.create(tenantId, name, account, roleKey, projectScope);
        rbacRepository.saveMember(member);
        return member;
    }

    public boolean updateMemberEnabled(String tenantId, String userId, boolean enabled) {
        return rbacRepository.updateMemberEnabled(tenantId, userId, enabled);
    }

    public boolean deleteMember(String tenantId, String userId) {
        return rbacRepository.deleteMember(tenantId, userId);
    }
}
