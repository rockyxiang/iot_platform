import { useEffect, useState } from 'react';
import { Button, Card, Drawer, Form, Input, Select, Space, Table, Tag, message } from 'antd';
import { EditOutlined, PlusOutlined, SettingOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router-dom';
import { productApi } from '@/api/product';
import { useScopeStore } from '@/stores/scopeStore';
import { useRbacStore } from '@/stores/rbacStore';
import { parseJsonField, type ProductItem, type ThingModel } from '@/types/iot';

const EMPTY_TSL: ThingModel = { version: '1.0', properties: [], events: [], services: [] };

export default function ProductsPage() {
  const navigate = useNavigate();
  const { tenantId } = useScopeStore();
  const hasPerm = useRbacStore((s) => s.hasPerm);
  const [list, setList] = useState<ProductItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const [editingProduct, setEditingProduct] = useState<ProductItem | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [form] = Form.useForm();

  const load = () => {
    setLoading(true);
    productApi
      .list()
      .then((res) => setList(res || []))
      .catch((e) => message.error(e.message))
      .finally(() => setLoading(false));
  };

  useEffect(load, [tenantId]);

  useEffect(() => {
    if (!open) return;
    form.setFieldsValue(
      editingProduct
        ? {
            product_key: editingProduct.product_key,
            name: editingProduct.name,
            node_type: editingProduct.node_type,
            description: editingProduct.description || ''
          }
        : {
            product_key: '',
            name: '',
            node_type: 'DIRECT',
            description: ''
          }
    );
  }, [open, editingProduct, form]);

  const openCreate = () => {
    if (!hasPerm('product:write')) return message.error('当前身份缺少 product:write 权限');
    setEditingProduct(null);
    setOpen(true);
  };

  const openEdit = (record: ProductItem) => {
    if (!hasPerm('product:write')) return message.error('当前身份缺少 product:write 权限');
    setEditingProduct(record);
    setOpen(true);
  };

  const handleSubmit = async () => {
    if (!hasPerm('product:write')) return message.error('当前身份缺少 product:write 权限');
    const vals = await form.validateFields();
    setSubmitting(true);
    try {
      if (editingProduct) {
        await productApi.update(editingProduct.product_key, {
          name: vals.name.trim(),
          node_type: vals.node_type,
          description: vals.description?.trim() || ''
        });
        message.success('产品信息已更新');
        setOpen(false);
        setEditingProduct(null);
        form.resetFields();
        load();
      } else {
        await productApi.create({ ...vals, thing_model: EMPTY_TSL });
        message.success('产品已创建，正在进入物模型设计器');
        setOpen(false);
        form.resetFields();
        navigate(`/products/${encodeURIComponent(vals.product_key)}/tsl`);
      }
    } catch (e: unknown) {
      message.error((e as Error).message);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Card
      title="产品与物模型定义"
      extra={
        <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
          创建产品
        </Button>
      }
      bodyStyle={{ padding: 0 }}
    >
      <Table
        rowKey="product_key"
        loading={loading}
        dataSource={list}
        columns={[
          { title: 'Product Key', dataIndex: 'product_key', render: (v) => <code>{v}</code> },
          { title: '产品名称', dataIndex: 'name', render: (v) => <strong>{v}</strong> },
          {
            title: '节点类型',
            dataIndex: 'node_type',
            render: (v: string) => (
              <Tag color={v === 'GATEWAY' ? 'cyan' : v === 'SUB_DEVICE' ? 'purple' : 'blue'}>{v}</Tag>
            )
          },
          {
            title: '物模型版本 / 能力',
            render: (_, record) => {
              const tsl = parseJsonField<ThingModel>(record.thing_model, EMPTY_TSL);
              return (
                <Space size={6}>
                  <Tag color="geekblue">v{tsl.version || '1.0'}</Tag>
                  <span>{`属性 ${tsl.properties?.length || 0} · 事件 ${tsl.events?.length || 0} · 服务 ${tsl.services?.length || 0}`}</span>
                </Space>
              );
            }
          },
          { title: '说明', dataIndex: 'description', render: (v) => v || '-' },
          {
            title: '操作',
            render: (_, record) => (
              <Space>
                <Button size="small" icon={<EditOutlined />} onClick={() => openEdit(record)}>
                  编辑
                </Button>
                <Button
                  type="primary"
                  size="small"
                  icon={<SettingOutlined />}
                  onClick={() => navigate(`/products/${encodeURIComponent(record.product_key)}/tsl`)}
                >
                  物模型设计器
                </Button>
              </Space>
            )
          }
        ]}
      />

      <Drawer
        title={editingProduct ? '编辑产品' : '创建产品'}
        open={open}
        width={520}
        onClose={() => {
          setOpen(false);
          setEditingProduct(null);
        }}
        destroyOnClose
        footer={
          <Space style={{ display: 'flex', justifyContent: 'flex-end' }}>
            <Button
              onClick={() => {
                setOpen(false);
                setEditingProduct(null);
              }}
            >
              取消
            </Button>
            <Button type="primary" loading={submitting} onClick={handleSubmit}>
              {editingProduct ? '保存修改' : '创建并设计物模型'}
            </Button>
          </Space>
        }
      >
        {open && (
          <Form
            key={editingProduct?.product_key || 'create'}
            form={form}
            layout="vertical"
            initialValues={
              editingProduct
                ? {
                    product_key: editingProduct.product_key,
                    name: editingProduct.name,
                    node_type: editingProduct.node_type,
                    description: editingProduct.description || ''
                  }
                : { node_type: 'DIRECT' }
            }
          >
            <Form.Item name="product_key" label="Product Key" rules={[{ required: true }]}>
              <Input placeholder="例如：radar_sensor_x1" disabled={!!editingProduct} />
            </Form.Item>
            <Form.Item name="name" label="产品名称" rules={[{ required: true }]}>
              <Input placeholder="例如：低空相控阵雷达" />
            </Form.Item>
            <Form.Item name="node_type" label="节点类型" rules={[{ required: true }]}>
              <Select
                options={[
                  { value: 'DIRECT', label: 'DIRECT（直连 MQTT 设备）' },
                  { value: 'GATEWAY', label: 'GATEWAY（边缘计算网关）' },
                  { value: 'SUB_DEVICE', label: 'SUB_DEVICE（边缘网关子设备）' }
                ]}
              />
            </Form.Item>
            <Form.Item name="description" label="产品描述">
              <Input.TextArea rows={3} placeholder="简要说明设备能力" />
            </Form.Item>
          </Form>
        )}
      </Drawer>
    </Card>
  );
}
