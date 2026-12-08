import { useEffect, useState } from 'react';
import { Button, Card, Form, Input, Modal, Popconfirm, Select, Table, Tag, message } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { ruleApi } from '@/api/rule';
import { useScopeStore } from '@/stores/scopeStore';
import { useRbacStore } from '@/stores/rbacStore';
import { parseJsonField, type ForwardRuleItem } from '@/types/iot';

export default function RulesPage() {
  const { tenantId, projectId } = useScopeStore();
  const hasPerm = useRbacStore((s) => s.hasPerm);
  const [list, setList] = useState<ForwardRuleItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm();
  const targetType = Form.useWatch('target_type', form);

  const load = () => {
    setLoading(true);
    ruleApi
      .list()
      .then((res) => setList(res || []))
      .catch((e) => message.error(e.message))
      .finally(() => setLoading(false));
  };

  useEffect(load, [tenantId, projectId]);

  const handleCreate = async () => {
    if (!hasPerm('rule:manage')) return message.error('当前身份缺少 rule:manage 权限');
    const v = await form.validateFields();
    try {
      await ruleApi.create({
        rule_id: v.rule_id.trim(),
        name: v.name.trim(),
        project_id: projectId || null,
        product_key: v.product_key || '*',
        message_type: v.message_type || '*',
        event_id: v.event_id || '*',
        target_type: v.target_type,
        target_config: v.target_type === 'WEBHOOK' ? { url: v.target_value.trim() } : { stream_key: v.target_value.trim() }
      });
      message.success('转发规则已创建');
      setOpen(false);
      form.resetFields();
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  const handleDelete = async (ruleId: string) => {
    if (!hasPerm('rule:manage')) return message.error('当前身份缺少 rule:manage 权限');
    try {
      await ruleApi.remove(ruleId);
      message.success('已删除规则');
      load();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  return (
    <Card
      title="数据转发规则"
      extra={
        <Button
          type="primary"
          icon={<PlusOutlined />}
          onClick={() => {
            if (!hasPerm('rule:manage')) return message.error('当前身份缺少 rule:manage 权限');
            setOpen(true);
          }}
        >
          新建转发规则
        </Button>
      }
      bodyStyle={{ padding: 0 }}
    >
      <Table
        rowKey="rule_id"
        loading={loading}
        dataSource={list}
        columns={[
          {
            title: '规则名称 / ID',
            render: (_, r) => (
              <div>
                <strong>{r.name}</strong>
                <div style={{ fontSize: 11, color: '#64748b' }}><code>{r.rule_id}</code></div>
              </div>
            )
          },
          {
            title: '匹配范围',
            render: (_, r) => (
              <span>
                产品 <code>{r.product_key}</code> · 类型 <code>{r.message_type}</code> · 事件 <code>{r.event_id}</code>
              </span>
            )
          },
          {
            title: '转发目标',
            render: (_, r) => {
              const cfg = parseJsonField<Record<string, unknown>>(r.target_config, {});
              return (
                <>
                  <Tag color={r.target_type === 'WEBHOOK' ? 'purple' : 'cyan'}>{r.target_type}</Tag>
                  <code>{String(cfg.url || cfg.stream_key || '-')}</code>
                </>
              );
            }
          },
          {
            title: '操作',
            render: (_, r) => (
              <Popconfirm title="确认删除此转发规则？" onConfirm={() => handleDelete(r.rule_id)}>
                <Button danger size="small">删除</Button>
              </Popconfirm>
            )
          }
        ]}
      />

      <Modal title="新建数据转发规则" open={open} onCancel={() => setOpen(false)} onOk={handleCreate} destroyOnClose>
        <Form
          form={form}
          layout="vertical"
          initialValues={{ product_key: '*', message_type: 'EVENT', event_id: '*', target_type: 'WEBHOOK' }}
        >
          <Form.Item name="rule_id" label="规则 ID" rules={[{ required: true }]}><Input placeholder="如 rule_biz_webhook" /></Form.Item>
          <Form.Item name="name" label="规则名称" rules={[{ required: true }]}><Input placeholder="如 紧急事件推外部系统" /></Form.Item>
          <Form.Item name="product_key" label="匹配产品 (* 表示全部)"><Input /></Form.Item>
          <Form.Item name="message_type" label="消息类型">
            <Select options={['EVENT', 'PROPERTY', 'STATUS', '*'].map((v) => ({ value: v, label: v }))} />
          </Form.Item>
          <Form.Item name="event_id" label="事件 ID (* 表示全部)"><Input /></Form.Item>
          <Form.Item name="target_type" label="目标类型">
            <Select options={[{ value: 'WEBHOOK', label: 'WEBHOOK (HTTP POST)' }, { value: 'REDIS_STREAM', label: 'REDIS_STREAM (高吞吐队列)' }]} />
          </Form.Item>
          <Form.Item
            name="target_value"
            label={targetType === 'REDIS_STREAM' ? 'Redis Stream Key' : 'Webhook URL'}
            rules={[{ required: true }]}
          >
            <Input placeholder={targetType === 'REDIS_STREAM' ? 'iot:stream:tenant_demo:events' : 'http://biz-app:9000/iot/callback'} />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  );
}
