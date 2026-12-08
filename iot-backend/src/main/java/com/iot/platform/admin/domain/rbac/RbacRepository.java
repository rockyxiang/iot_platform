package com.iot.platform.admin.domain.rbac;

import java.util.List;
import java.util.Optional;

/**
 * RBAC 角色与成员仓储端口
 */
public interface RbacRepository {

    List<Role> findAllRoles();

    Optional<Role> findRoleByKey(String roleKey);

    void upsertRole(Role role);

    boolean deleteCustomRole(String roleKey);

    List<TenantMember> findMembersByTenant(String tenantId);

    void saveMember(TenantMember member);

    boolean updateMemberEnabled(String tenantId, String userId, boolean enabled);

    boolean deleteMember(String tenantId, String userId);
}
