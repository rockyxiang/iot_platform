import { useEffect, useState } from 'react';
import { Button, Card, Checkbox, Form, Input, Modal, Popconfirm, Select, Switch, Table, Tabs, Tag, message } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { useScopeStore } from '@/stores/scopeStore';
import { PERMISSIONS_CATALOG, useRbacStore } from '@/stores/rbacStore';
import { rbacApi, type RoleDto, type TenantMemberDto } from '@/api/rbac';

export default function RbacPage() {
  const { tenantId, projects } = useScopeStore();
  const { roles, setRoles, hasPerm } = useRbacStore();

  const [members, setMembers] = useState<TenantMemberDto[]>([]);
  const [loading, setLoading] = useState(false);

  const [userOpen, setUserOpen] = useState(false);
  const [roleOpen, setRoleOpen] = useState(false);
  const [editingRole, setEditingRole] = useState<RoleDto | null>(null);
  const [userForm] = Form.useForm();
  const [roleForm] = Form.useForm();

  const load = () => {
    setLoading(true);
    Promise.all([rbacApi.listRoles(), rbacApi.listMembers()])
      .then(([roleList, memberList]) => {
        setRoles(roleList || []);
        setMembers(memberList || []);
      })
      .catch((e) => message.error(e.message))
      .finally(() => setLoading(false));
  };

  useEffect(load, [tenantId]);

  useEffect(() => {
    if (!roleOpen) return;
    roleForm.setFieldsValue(
      editingRole
        ? {
            role_key: editingRole.role_key,
            name: editingRole.name,
            description: editingRole.description || '',
            permissions: editingRole.permissions
          }
        : { role_key: '', name: '', description: '', permissions: ['log:read'] }
    );
  }, [roleOpen, editingRole, roleForm]);

  const handleAddUser = async () => {
    if (!hasPerm('rbac:manage')) return message.error('当前身份缺少 rbac:manage 权限');
    const v = await userForm.validateFields();
    try {
      await rbacApi.addMember({
        name: v.name.trim(),
        account: v.account.trim(),
        role_key: v.role_key,
        project_scope: v.project_scope
      });
      message.success('已添加成员');
      setUserOpen(false);
      userForm.resetFields();
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  const handleToggleMember = async (userId: string, enabled: boolean) => {
    try {
      await rbacApi.updateMemberStatus(userId, enabled);
      message.success(enabled ? '已启用成员' : '已禁用成员');
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  const handleRemoveMember = async (userId: string) => {
    try {
      await rbacApi.deleteMember(userId);
      message.success('已移除成员');
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  const openRoleModal = (role: RoleDto | null) => {
    if (!hasPerm('rbac:manage')) return message.error('当前身份缺少 rbac:manage 权限');
    setEditingRole(role);
    setRoleOpen(true);
  };

  const handleSaveRole = async () => {
    const v = await roleForm.validateFields();
    try {
      await rbacApi.upsertRole({
        role_key: v.role_key.trim(),
        name: v.name.trim(),
        description: v.description?.trim() || '',
        permissions: v.permissions || []
      });
      message.success('角色权限已保存');
      setRoleOpen(false);
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  const handleDeleteRole = async (roleKey: string) => {
    try {
      await rbacApi.deleteRole(roleKey);
      message.success('已删除角色');
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  return (
    <Card>
      <Tabs
        items={[
          {
            key: 'users',
            label: '成员管理',
            children: (
              <>
                <div style={{ marginBottom: 12, textAlign: 'right' }}>
                  <Button
                    type="primary"
                    icon={<PlusOutlined />}
                    onClick={() => {
                      if (!hasPerm('rbac:manage')) return message.error('当前身份缺少 rbac:manage 权限');
                      setUserOpen(true);
                    }}
                  >
                    添加成员
                  </Button>
                </div>
                <Table
                  rowKey="user_id"
                  loading={loading}
                  dataSource={members}
                  columns={[
                    {
                      title: '成员姓名 / 账号',
                      render: (_, r) => (
                        <div>
                          <strong>{r.name}</strong>
                          <div style={{ fontSize: 12, color: '#64748b' }}>{r.account}</div>
                        </div>
                      )
                    },
                    {
                      title: '绑定角色',
                      dataIndex: 'role_key',
                      render: (rk: string) => {
                        const role = roles.find((x) => x.role_key === rk);
                        return <Tag color={rk === 'tenant_admin' ? 'purple' : rk === 'ops_engineer' ? 'cyan' : 'default'}>{role?.name || rk}</Tag>;
                      }
                    },
                    {
                      title: '授权项目空间',
                      dataIndex: 'project_scope',
                      render: (v: string) => (v === '*' ? <Tag color="blue">全部项目空间</Tag> : <code>{v}</code>)
                    },
                    {
                      title: '状态',
                      dataIndex: 'enabled',
                      render: (v: boolean, r) => (
                        <Switch checked={v} onChange={(checked) => handleToggleMember(r.user_id, checked)} />
                      )
                    },
                    {
                      title: '操作',
                      render: (_, r) => (
                        <Popconfirm title="确认移除该成员？" onConfirm={() => handleRemoveMember(r.user_id)}>
                          <Button danger size="small">移除</Button>
                        </Popconfirm>
                      )
                    }
                  ]}
                />
              </>
            )
          },
          {
            key: 'roles',
            label: '角色与权限点',
            children: (
              <>
                <div style={{ marginBottom: 12, textAlign: 'right' }}>
                  <Button type="primary" icon={<PlusOutlined />} onClick={() => openRoleModal(null)}>
                    新建角色
                  </Button>
                </div>
                <Table
                  rowKey="role_key"
                  loading={loading}
                  dataSource={roles}
                  columns={[
                    {
                      title: '角色',
                      render: (_, r) => (
                        <div>
                          <strong>{r.name}</strong>
                          <div style={{ fontSize: 12, color: '#64748b' }}><code>{r.role_key}</code></div>
                        </div>
                      )
                    },
                    { title: '说明', dataIndex: 'description', render: (v) => v || '-' },
                    {
                      title: '已授权限点',
                      dataIndex: 'permissions',
                      render: (perms: string[]) =>
                        (perms || []).map((code) => {
                          const p = PERMISSIONS_CATALOG.find((x) => x.code === code);
                          return <Tag color="blue" key={code}>{p?.label || code}</Tag>;
                        })
                    },
                    {
                      title: '操作',
                      render: (_, r) => (
                        <>
                          <Button size="small" onClick={() => openRoleModal(r)} style={{ marginRight: 8 }}>
                            配置权限
                          </Button>
                          {!r.builtin && (
                            <Popconfirm title="确认删除此自定义角色？" onConfirm={() => handleDeleteRole(r.role_key)}>
                              <Button danger size="small">删除</Button>
                            </Popconfirm>
                          )}
                        </>
                      )
                    }
                  ]}
                />
              </>
            )
          }
        ]}
      />

      <Modal title="添加租户成员" open={userOpen} onCancel={() => setUserOpen(false)} onOk={handleAddUser} destroyOnClose>
        <Form form={userForm} layout="vertical" initialValues={{ role_key: 'ops_engineer', project_scope: '*' }}>
          <Form.Item name="name" label="成员姓名" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="account" label="登录账号 / 邮箱" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="role_key" label="分配角色" rules={[{ required: true }]}>
            <Select options={roles.map((r) => ({ value: r.role_key, label: r.name }))} />
          </Form.Item>
          <Form.Item name="project_scope" label="项目空间范围">
            <Select options={[{ value: '*', label: '全部项目空间' }, ...projects.map((p) => ({ value: p.project_id, label: p.name }))]} />
          </Form.Item>
        </Form>
      </Modal>

      <Modal title={editingRole ? `配置角色 — ${editingRole.name}` : '新建角色'} open={roleOpen} onCancel={() => setRoleOpen(false)} onOk={handleSaveRole} destroyOnClose>
        {roleOpen && (
          <Form
            key={editingRole?.role_key || 'create'}
            form={roleForm}
            layout="vertical"
            initialValues={
              editingRole
                ? {
                    role_key: editingRole.role_key,
                    name: editingRole.name,
                    description: editingRole.description || '',
                    permissions: editingRole.permissions
                  }
                : { role_key: '', name: '', description: '', permissions: ['log:read'] }
            }
          >
            <Form.Item name="role_key" label="角色标识" rules={[{ required: true }]}><Input disabled={!!editingRole} /></Form.Item>
            <Form.Item name="name" label="角色名称" rules={[{ required: true }]}><Input /></Form.Item>
            <Form.Item name="description" label="角色描述"><Input /></Form.Item>
            <Form.Item name="permissions" label="功能权限点">
              <Checkbox.Group
                style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 8 }}
                options={PERMISSIONS_CATALOG.map((p) => ({ value: p.code, label: `${p.label} (${p.code})` }))}
              />
            </Form.Item>
          </Form>
        )}
      </Modal>
    </Card>
  );
}
