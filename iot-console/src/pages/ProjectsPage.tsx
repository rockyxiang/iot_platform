import { useEffect, useState } from 'react';
import { Button, Card, Form, Input, Modal, Table, message } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { projectApi } from '@/api/project';
import { useScopeStore } from '@/stores/scopeStore';
import { useRbacStore } from '@/stores/rbacStore';
import { formatDateTime } from '@/utils/formatTime';
import type { ProjectItem } from '@/types/iot';

export default function ProjectsPage() {
  const { tenantId, setProjects } = useScopeStore();
  const hasPerm = useRbacStore((s) => s.hasPerm);
  const [list, setList] = useState<ProjectItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm();

  const load = () => {
    setLoading(true);
    projectApi
      .list()
      .then((res) => {
        setList(res || []);
        setProjects(res || []);
      })
      .catch((e) => message.error(e.message))
      .finally(() => setLoading(false));
  };

  useEffect(load, [tenantId]);

  const handleCreate = async () => {
    if (!hasPerm('project:manage')) {
      message.error('当前身份缺少 project:manage 权限');
      return;
    }
    const vals = await form.validateFields();
    try {
      await projectApi.create(vals);
      message.success('项目空间创建成功');
      setOpen(false);
      form.resetFields();
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  return (
    <Card
      title="项目空间列表"
      extra={
        <Button
          type="primary"
          icon={<PlusOutlined />}
          onClick={() => {
            if (!hasPerm('project:manage')) return message.error('当前身份缺少 project:manage 权限');
            setOpen(true);
          }}
        >
          新建项目空间
        </Button>
      }
      bodyStyle={{ padding: 0 }}
    >
      <Table
        rowKey="project_id"
        loading={loading}
        dataSource={list}
        columns={[
          { title: '项目 ID', dataIndex: 'project_id', render: (v) => <code>{v}</code> },
          { title: '项目名称', dataIndex: 'name', render: (v) => <strong>{v}</strong> },
          { title: '描述', dataIndex: 'description', render: (v) => v || '-' },
          { title: '创建时间', dataIndex: 'created_at', width: 180, render: (v: string) => formatDateTime(v) }
        ]}
      />

      <Modal title="新建项目空间" open={open} onCancel={() => setOpen(false)} onOk={handleCreate} destroyOnClose>
        <Form form={form} layout="vertical">
          <Form.Item name="project_id" label="项目 ID" rules={[{ required: true }]}>
            <Input placeholder="例如：proj_airport_north" />
          </Form.Item>
          <Form.Item name="name" label="项目名称" rules={[{ required: true }]}>
            <Input placeholder="例如：北区低空防务空间" />
          </Form.Item>
          <Form.Item name="description" label="描述">
            <Input.TextArea rows={2} placeholder="可选项目说明" />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  );
}
