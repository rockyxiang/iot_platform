import { useEffect } from 'react';
import { Button, Layout, Select, Space, Tag, message } from 'antd';
import { LogoutOutlined, UserOutlined } from '@ant-design/icons';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useScopeStore } from '@/stores/scopeStore';
import { useRbacStore } from '@/stores/rbacStore';
import { useAuthStore } from '@/stores/authStore';
import { projectApi } from '@/api/project';
import { rbacApi } from '@/api/rbac';
import { authApi } from '@/api/auth';

const { Sider, Header, Content } = Layout;

const MENU_GROUPS = [
  {
    label: '监控总览',
    items: [{ key: '/dashboard', icon: '📊', label: '平台概览' }]
  },
  {
    label: '空间与物模型',
    items: [
      { key: '/projects', icon: '🗂️', label: '项目空间' },
      { key: '/products', icon: '📦', label: '产品与物模型' },
      { key: '/devices', icon: '📡', label: '设备管理' }
    ]
  },
  {
    label: '流转与审计',
    items: [
      { key: '/rules', icon: '🔀', label: '数据转发规则' },
      { key: '/logs', icon: '🧾', label: '事件与指令审计' }
    ]
  },
  {
    label: '系统与权限',
    items: [{ key: '/rbac', icon: '🔐', label: '用户与角色权限' }]
  }
];

const ALL_ITEMS = MENU_GROUPS.flatMap((g) => g.items);

export default function MainLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const { tenantId, projectId, projects, setProjectId, setProjects } = useScopeStore();
  const { setRoles } = useRbacStore();
  const { user, clearSession } = useAuthStore();

  useEffect(() => {
    projectApi
      .list()
      .then((list) => setProjects(list || []))
      .catch(() => setProjects([]));
    rbacApi
      .listRoles()
      .then((list) => setRoles(list || []))
      .catch(() => {});
  }, [tenantId, setProjects, setRoles]);

  const handleLogout = async () => {
    try {
      await authApi.logout();
    } catch {
      // ignore network error on logout
    }
    clearSession();
    message.success('已安全退出登录');
    navigate('/login', { replace: true });
  };

  const activeItem = ALL_ITEMS.find((m) => location.pathname.startsWith(m.key)) || ALL_ITEMS[0];

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider width={236} className="iot-sider" style={{ position: 'sticky', top: 0, height: '100vh' }}>
        <div className="iot-logo">
          <div className="iot-logo-mark">IoT</div>
          <div>
            <div className="iot-logo-title">IoT Platform</div>
            <div className="iot-logo-sub">云边协同多租户控制台</div>
          </div>
        </div>

        <div className="iot-menu">
          {MENU_GROUPS.map((group) => (
            <div key={group.label}>
              <div className="iot-menu-group">{group.label}</div>
              {group.items.map((item) => {
                const isActive = activeItem.key === item.key;
                return (
                  <div
                    key={item.key}
                    className={`iot-menu-item${isActive ? ' active' : ''}`}
                    onClick={() => navigate(item.key)}
                  >
                    <span style={{ width: 18, textAlign: 'center', fontSize: 14 }}>{item.icon}</span>
                    <span>{item.label}</span>
                  </div>
                );
              })}
            </div>
          ))}
        </div>

        <div className="iot-sider-status">
          <div style={{ color: '#e2e8f0', fontWeight: 600, marginBottom: 4 }}>基础设施状态</div>
          <div className="iot-status-row">
            <span><span className="status-dot green" />VerneMQ 2.0</span>
            <span>MQTT</span>
          </div>
          <div className="iot-status-row">
            <span><span className="status-dot green" />TimescaleDB</span>
            <span>PG 16</span>
          </div>
          <div className="iot-status-row">
            <span><span className="status-dot green" />Redis Stream</span>
            <span>Online</span>
          </div>
        </div>
      </Sider>

      <Layout>
        <Header className="iot-topbar">
          <div style={{ fontSize: 16, fontWeight: 700, color: '#0f172a' }}>{activeItem.label}</div>

          <Space size={10}>
            <div className="scope-pill">
              <span className="scope-pill-label">租户</span>
              <span style={{ fontSize: 12, fontWeight: 600, color: '#0f172a', padding: '0 6px' }}>
                {user?.tenant_id || tenantId}
              </span>
            </div>

            <div className="scope-pill">
              <span className="scope-pill-label">项目空间</span>
              <Select
                size="small"
                variant="borderless"
                style={{ width: 148 }}
                value={projectId}
                options={[
                  { value: '', label: '全部项目空间' },
                  ...projects.map((p) => ({ value: p.project_id, label: p.name }))
                ]}
                onChange={(val) => setProjectId(val)}
              />
            </div>

            <div className="scope-pill" style={{ gap: 6, paddingRight: 8 }}>
              <UserOutlined style={{ color: '#2563eb' }} />
              <span style={{ fontSize: 12, fontWeight: 600, color: '#0f172a' }}>
                {user?.name || user?.account}
              </span>
              <Tag color="blue" style={{ margin: 0, fontSize: 11 }}>
                {user?.role_name || user?.role_key}
              </Tag>
            </div>

            <Button size="small" icon={<LogoutOutlined />} onClick={handleLogout}>
              退出
            </Button>
          </Space>
        </Header>

        <Content style={{ padding: '22px 26px 40px' }}>
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  );
}
