-- =====================================================================
-- V6: 为 iot_users 增加登录密码哈希字段，并初始化默认演示账号（密码均为 123456）
-- =====================================================================

ALTER TABLE iot_users
    ADD COLUMN IF NOT EXISTS password_hash VARCHAR(255) NOT NULL
        DEFAULT 'sha256:iot_salt_v1:a62bc4419bbf9f7d11a2c4c787aad652520a525e54ee709d41cbd29520739fec';

INSERT INTO iot_users (user_id, tenant_id, name, account, role_key, project_scope, enabled, password_hash)
VALUES
    ('u_demo_admin',  'tenant_demo', '系统管理员', 'admin',  'tenant_admin', '*', TRUE, 'sha256:iot_salt_v1:a62bc4419bbf9f7d11a2c4c787aad652520a525e54ee709d41cbd29520739fec'),
    ('u_demo_ops',    'tenant_demo', '运维工程师', 'ops',    'ops_engineer', '*', TRUE, 'sha256:iot_salt_v1:a62bc4419bbf9f7d11a2c4c787aad652520a525e54ee709d41cbd29520739fec'),
    ('u_demo_viewer', 'tenant_demo', '只读观察员', 'viewer', 'viewer',       '*', TRUE, 'sha256:iot_salt_v1:a62bc4419bbf9f7d11a2c4c787aad652520a525e54ee709d41cbd29520739fec')
ON CONFLICT (tenant_id, account) DO NOTHING;
