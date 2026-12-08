import { useState } from 'react';
import { Button, Card, Form, Input, Select, Space, Tag, message } from 'antd';
import { LockOutlined, SafetyCertificateOutlined, UserOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router-dom';
import { authApi } from '@/api/auth';
import { useAuthStore } from '@/stores/authStore';

const DEMO_ACCOUNTS = [
  { account: 'admin', label: '管理员 (admin)', color: 'blue' },
  { account: 'ops', label: '运维 (ops)', color: 'cyan' },
  { account: 'viewer', label: '只读 (viewer)', color: 'default' }
];

export default function LoginPage() {
  const navigate = useNavigate();
  const setSession = useAuthStore((s) => s.setSession);
  const [form] = Form.useForm();
  const [loading, setLoading] = useState(false);

  const handleLogin = async (values: { tenant_id: string; account: string; password: string }) => {
    setLoading(true);
    try {
      const res = await authApi.login(values);
      setSession(res.token, res.user);
      message.success(`欢迎回来，${res.user.name}（${res.user.role_name}）`);
      navigate('/dashboard', { replace: true });
    } catch (e: unknown) {
      message.error((e as Error).message);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div
      style={{
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        background: 'radial-gradient(circle at 20% 20%, #1e293b 0%, #0f172a 55%, #020617 100%)',
        padding: 24
      }}
    >
      <Card
        style={{
          width: 420,
          borderRadius: 16,
          boxShadow: '0 24px 60px rgba(0, 0, 0, 0.45)',
          border: '1px solid rgba(148, 163, 184, 0.18)'
        }}
        styles={{ body: { padding: '32px 32px 24px' } }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 24 }}>
          <div
            style={{
              width: 42,
              height: 42,
              borderRadius: 12,
              background: 'linear-gradient(135deg, #2563eb, #06b6d4)',
              color: '#fff',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              fontWeight: 800,
              fontSize: 16
            }}
          >
            IoT
          </div>
          <div>
            <div style={{ fontSize: 19, fontWeight: 700, color: '#0f172a', lineHeight: 1.2 }}>IoT Platform 控制台</div>
            <div style={{ fontSize: 12, color: '#64748b', marginTop: 2 }}>低空无人机 RID 侦测与设备管理平台</div>
          </div>
        </div>

        <Form
          form={form}
          layout="vertical"
          initialValues={{ tenant_id: 'tenant_demo', account: 'admin', password: '' }}
          onFinish={handleLogin}
        >
          <Form.Item name="tenant_id" label="所属租户" rules={[{ required: true, message: '请选择租户' }]}>
            <Select
              size="large"
              options={[{ value: 'tenant_demo', label: '默认演示租户 (tenant_demo)' }]}
            />
          </Form.Item>

          <Form.Item name="account" label="登录账号" rules={[{ required: true, message: '请输入账号' }]}>
            <Input size="large" prefix={<UserOutlined />} placeholder="请输入账号，如 admin" />
          </Form.Item>

          <Form.Item name="password" label="登录密码" rules={[{ required: true, message: '请输入密码' }]}>
            <Input.Password size="large" prefix={<LockOutlined />} placeholder="请输入密码（默认 123456）" />
          </Form.Item>

          <Form.Item style={{ marginBottom: 14 }}>
            <Button type="primary" htmlType="submit" size="large" block loading={loading}>
              立即登录
            </Button>
          </Form.Item>
        </Form>

        <div
          style={{
            borderTop: '1px solid #f1f5f9',
            paddingTop: 14,
            fontSize: 12,
            color: '#64748b'
          }}
        >
          <div style={{ marginBottom: 8, display: 'flex', alignItems: 'center', gap: 6 }}>
            <SafetyCertificateOutlined />
            <span>快速填入演示账号（默认密码均为 <code>123456</code>）：</span>
          </div>
          <Space size={6} wrap>
            {DEMO_ACCOUNTS.map((item) => (
              <Tag
                key={item.account}
                color={item.color}
                style={{ cursor: 'pointer', margin: 0 }}
                onClick={() => form.setFieldsValue({ account: item.account, password: '123456' })}
              >
                {item.label}
              </Tag>
            ))}
          </Space>
        </div>
      </Card>
    </div>
  );
}
