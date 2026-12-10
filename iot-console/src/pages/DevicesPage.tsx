import { useCallback, useEffect, useState } from 'react';
import {
  Alert,
  Badge,
  Button,
  Card,
  Drawer,
  Form,
  Input,
  Modal,
  Popconfirm,
  Select,
  Space,
  Switch,
  Table,
  Tabs,
  Tag,
  Upload,
  message
} from 'antd';
import { DeleteOutlined, DownloadOutlined, EditOutlined, PlusOutlined, UploadOutlined } from '@ant-design/icons';
import { deviceApi } from '@/api/device';
import { productApi } from '@/api/product';
import { useScopeStore } from '@/stores/scopeStore';
import { useRbacStore } from '@/stores/rbacStore';
import { formatDateTime } from '@/utils/formatTime';
import { parseJsonField, type BatchRegisterResponse, type DeviceItem, type ProductItem, type ThingModel } from '@/types/iot';

function downloadCsv(filename: string, content: string) {
  const blob = new Blob(['\ufeff' + content], { type: 'text/csv;charset=utf-8;' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

export default function DevicesPage() {
  const { tenantId, projectId, projects } = useScopeStore();
  const hasPerm = useRbacStore((s) => s.hasPerm);

  // 分页与筛选状态
  const [devices, setDevices] = useState<DeviceItem[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [keyword, setKeyword] = useState('');
  const [productFilter, setProductFilter] = useState<string>('');
  const [statusFilter, setStatusFilter] = useState<string>('');
  const [loading, setLoading] = useState(false);

  const [products, setProducts] = useState<ProductItem[]>([]);
  const [gateways, setGateways] = useState<DeviceItem[]>([]);

  // Single register
  const [regOpen, setRegOpen] = useState(false);
  const [regForm] = Form.useForm();

  // Edit device drawer
  const [editingDev, setEditingDev] = useState<DeviceItem | null>(null);
  const [editForm] = Form.useForm();
  const [editSubmitting, setEditSubmitting] = useState(false);

  // Batch import
  const [batchOpen, setBatchOpen] = useState(false);
  const [batchForm] = Form.useForm();
  const [batchCsv, setBatchCsv] = useState('');
  const [batchResult, setBatchResult] = useState<BatchRegisterResponse | null>(null);
  const [batchSubmitting, setBatchSubmitting] = useState(false);

  // Drawer (Shadow / Invoke / SubDevices)
  const [activeDev, setActiveDev] = useState<DeviceItem | null>(null);
  const [subDevices, setSubDevices] = useState<DeviceItem[]>([]);
  const [dbgService, setDbgService] = useState('');
  const [dbgParams, setDbgParams] = useState('{}');
  const [dbgReply, setDbgReply] = useState<string>('');
  const [dbgLoading, setDbgLoading] = useState(false);

  const loadMeta = useCallback(() => {
    Promise.all([productApi.list().catch(() => []), deviceApi.listGateways().catch(() => [])]).then(([p, g]) => {
      setProducts(p || []);
      setGateways(g || []);
    });
  }, []);

  const loadPage = useCallback(() => {
    setLoading(true);
    deviceApi
      .listPage({
        page,
        pageSize,
        keyword: keyword.trim() || undefined,
        productKey: productFilter || undefined,
        online: statusFilter === '' ? undefined : statusFilter === 'online'
      })
      .then((res) => {
        setDevices(res?.items || []);
        setTotal(res?.total || 0);
      })
      .catch((e) => message.error(e.message))
      .finally(() => setLoading(false));
  }, [page, pageSize, keyword, productFilter, statusFilter]);

  useEffect(() => {
    setPage(1);
    loadMeta();
  }, [tenantId, projectId, loadMeta]);

  useEffect(() => {
    loadPage();
  }, [tenantId, projectId, loadPage]);

  useEffect(() => {
    if (!editingDev) return;
    editForm.setFieldsValue({
      device_id: editingDev.device_id,
      project_id: editingDev.project_id,
      name: editingDev.name || '',
      parent_device_id: editingDev.parent_device_id || undefined,
      enabled: editingDev.enabled !== false,
      device_secret: ''
    });
  }, [editingDev, editForm]);

  const handleRegister = async () => {
    if (!hasPerm('device:write')) return message.error('当前身份缺少 device:write 权限');
    const vals = await regForm.validateFields();
    try {
      await deviceApi.register(vals);
      message.success('设备注册成功');
      setRegOpen(false);
      regForm.resetFields();
      loadMeta();
      loadPage();
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  const parseCsvRows = (text: string) =>
    text
      .split(/\r?\n/)
      .map((l) => l.trim())
      .filter((l) => l && !l.toLowerCase().startsWith('device_key,'))
      .map((line) => {
        const [device_key = '', name = '', device_secret = ''] = line.split(',').map((c) => c.trim());
        return { device_key, name: name || device_key, device_secret: device_secret || undefined };
      });

  const handleBatchSubmit = async () => {
    if (!hasPerm('device:write')) return message.error('当前身份缺少 device:write 权限');
    const vals = await batchForm.validateFields();
    const rows = parseCsvRows(batchCsv);
    if (!rows.length) return message.warning('请先上传 CSV 或粘贴设备清单');
    setBatchSubmitting(true);
    try {
      const res = await deviceApi.batchRegister({ ...vals, devices: rows });
      setBatchResult(res);
      message.success(`批量导入完成：成功 ${res.success_count} 台，失败 ${res.failed_count} 台`);
      loadMeta();
      loadPage();
    } catch (e: unknown) {
      message.error((e as Error).message);
    } finally {
      setBatchSubmitting(false);
    }
  };

  const openDetail = (dev: DeviceItem) => {
    setActiveDev(dev);
    setDbgReply('');
    const prod = products.find((p) => p.product_key === dev.product_key);
    const tsl = parseJsonField<ThingModel>(prod?.thing_model, { version: '1.0', properties: [], events: [], services: [] });
    setDbgService(tsl.services?.[0]?.identifier || '');
    setDbgParams('{}');
    if (prod?.node_type === 'GATEWAY') {
      deviceApi
        .listSubDevices(dev.product_key, dev.device_key)
        .then((res) => setSubDevices(res || []))
        .catch(() => setSubDevices([]));
    } else {
      setSubDevices([]);
    }
  };

  const handleInvoke = async () => {
    if (!activeDev) return;
    if (!hasPerm('device:invoke')) return message.error('当前身份缺少 device:invoke 权限');
    let parsed: Record<string, unknown>;
    try {
      parsed = JSON.parse(dbgParams || '{}');
    } catch {
      return message.error('入参 JSON 格式错误');
    }
    setDbgLoading(true);
    try {
      const resp = await deviceApi.invokeService(activeDev.product_key, activeDev.device_key, dbgService, parsed);
      setDbgReply(JSON.stringify(resp, null, 2));
      message.success('指令执行完成');
    } catch (e: unknown) {
      setDbgReply(`错误: ${(e as Error).message}`);
      message.error((e as Error).message);
    } finally {
      setDbgLoading(false);
    }
  };

  const activeProd = activeDev ? products.find((p) => p.product_key === activeDev.product_key) : null;
  const activeTsl = parseJsonField<ThingModel>(activeProd?.thing_model, { version: '1.0', properties: [], events: [], services: [] });

  return (
    <Card
      title="设备管理"
      extra={
        <Space wrap>
          <Input.Search
            placeholder="搜索 device_key / 名称"
            allowClear
            style={{ width: 200 }}
            onSearch={(val) => {
              setKeyword(val);
              setPage(1);
            }}
            onChange={(e) => {
              if (!e.target.value) {
                setKeyword('');
                setPage(1);
              }
            }}
          />
          <Select
            style={{ width: 160 }}
            value={productFilter}
            onChange={(val) => {
              setProductFilter(val);
              setPage(1);
            }}
            options={[
              { value: '', label: '全部产品' },
              ...products.map((p) => ({ value: p.product_key, label: p.name }))
            ]}
          />
          <Select
            style={{ width: 110 }}
            value={statusFilter}
            onChange={(val) => {
              setStatusFilter(val);
              setPage(1);
            }}
            options={[
              { value: '', label: '全部状态' },
              { value: 'online', label: '在线' },
              { value: 'offline', label: '离线' }
            ]}
          />
          <Button
            icon={<UploadOutlined />}
            onClick={() => {
              if (!hasPerm('device:write')) return message.error('当前身份缺少 device:write 权限');
              setBatchResult(null);
              setBatchCsv('');
              setBatchOpen(true);
            }}
          >
            批量导入
          </Button>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              if (!hasPerm('device:write')) return message.error('当前身份缺少 device:write 权限');
              setRegOpen(true);
            }}
          >
            注册设备
          </Button>
        </Space>
      }
      bodyStyle={{ padding: 0 }}
    >
      <Table
        rowKey="device_id"
        loading={loading}
        dataSource={devices}
        pagination={{
          current: page,
          pageSize,
          total,
          showSizeChanger: true,
          pageSizeOptions: ['10', '20', '50', '100'],
          showTotal: (t) => `共 ${t} 台设备`,
          onChange: (nextPage, nextSize) => {
            setPage(nextSize !== pageSize ? 1 : nextPage);
            setPageSize(nextSize);
          }
        }}
        columns={[
          { title: '设备标识 (device_id)', dataIndex: 'device_id', render: (v) => <code>{v}</code> },
          { title: '名称', dataIndex: 'name', render: (v) => <strong>{v || '-'}</strong> },
          {
            title: '节点 / 归属网关',
            render: (_, r) => {
              const p = products.find((x) => x.product_key === r.product_key);
              const nt = p?.node_type || 'DIRECT';
              return (
                <div>
                  <Tag color={nt === 'GATEWAY' ? 'cyan' : nt === 'SUB_DEVICE' ? 'purple' : 'blue'}>{nt}</Tag>
                  {r.parent_device_id && <div style={{ fontSize: 11, color: '#64748b' }}>↳ {r.parent_device_id}</div>}
                </div>
              );
            }
          },
          {
            title: '项目空间',
            dataIndex: 'project_id',
            render: (v: string) => {
              const proj = projects.find((p) => p.project_id === v);
              return proj ? proj.name : v || '-';
            }
          },
          {
            title: '状态',
            dataIndex: 'online_status',
            render: (v: boolean, r: DeviceItem) => (
              <Space size={6}>
                <Badge status={v ? 'success' : 'default'} text={v ? '在线' : '离线'} />
                {r.enabled === false && <Tag color="red">已禁用</Tag>}
              </Space>
            )
          },
          { title: '最后活跃', dataIndex: 'last_seen_at', width: 180, render: (v: string) => formatDateTime(v) },
          {
            title: '操作',
            render: (_, r) => (
              <Space size={6}>
                {hasPerm('device:invoke') && (
                  <Button type="primary" size="small" onClick={() => openDetail(r)}>
                    影子 / 调试
                  </Button>
                )}
                {hasPerm('device:write') && (
                  <>
                    <Button
                      size="small"
                      icon={<EditOutlined />}
                      onClick={() => {
                        setEditingDev(r);
                      }}
                    >
                      编辑
                    </Button>
                    <Popconfirm
                      title="确认删除该设备？"
                      description={`删除后 ${r.device_id} 将无法通过 MQTT 鉴权接入`}
                      okText="确认删除"
                      cancelText="取消"
                      okButtonProps={{ danger: true }}
                      onConfirm={async () => {
                        try {
                          await deviceApi.remove(r.product_key, r.device_key);
                          message.success('设备已删除');
                          if (activeDev?.device_id === r.device_id) setActiveDev(null);
                          loadPage();
                          loadMeta();
                        } catch (e: unknown) {
                          message.error((e as Error).message);
                        }
                      }}
                    >
                      <Button danger size="small" icon={<DeleteOutlined />}>
                        删除
                      </Button>
                    </Popconfirm>
                  </>
                )}
                {!hasPerm('device:invoke') && !hasPerm('device:write') && (
                  <span style={{ color: '#94a3b8', fontSize: 12 }}>仅查看</span>
                )}
              </Space>
            )
          }
        ]}
      />

      {/* Edit Device Drawer */}
      <Drawer
        title={editingDev ? `编辑设备 · ${editingDev.device_id}` : '编辑设备'}
        open={!!editingDev}
        width={520}
        onClose={() => setEditingDev(null)}
        destroyOnClose
        footer={
          <Space style={{ display: 'flex', justifyContent: 'flex-end' }}>
            <Button onClick={() => setEditingDev(null)}>取消</Button>
            <Button
              type="primary"
              loading={editSubmitting}
              onClick={async () => {
                if (!editingDev) return;
                const vals = await editForm.validateFields();
                setEditSubmitting(true);
                try {
                  await deviceApi.update(editingDev.product_key, editingDev.device_key, {
                    project_id: vals.project_id,
                    name: vals.name,
                    parent_device_id: vals.parent_device_id || null,
                    enabled: vals.enabled,
                    device_secret: vals.device_secret?.trim() || undefined
                  });
                  message.success('设备信息已更新');
                  setEditingDev(null);
                  loadPage();
                  loadMeta();
                } catch (e: unknown) {
                  message.error((e as Error).message);
                } finally {
                  setEditSubmitting(false);
                }
              }}
            >
              保存修改
            </Button>
          </Space>
        }
      >
        {editingDev && (
          <Form
            key={editingDev.device_id}
            form={editForm}
            layout="vertical"
            initialValues={{
              device_id: editingDev.device_id,
              project_id: editingDev.project_id,
              name: editingDev.name || '',
              parent_device_id: editingDev.parent_device_id || undefined,
              enabled: editingDev.enabled !== false,
              device_secret: ''
            }}
          >
            <Form.Item name="device_id" label="设备标识 (device_id)">
              <Input disabled />
            </Form.Item>
            <Form.Item name="name" label="设备名称" rules={[{ required: true, message: '请输入设备名称' }]}>
              <Input placeholder="例如：侦测站-东区1号" />
            </Form.Item>
            <Form.Item name="project_id" label="所属项目空间" rules={[{ required: true }]}>
              <Select options={projects.map((p) => ({ value: p.project_id, label: p.name }))} />
            </Form.Item>
            {gateways.length > 0 && (
              <Form.Item name="parent_device_id" label="所属边缘网关（可选）">
                <Select allowClear options={gateways.map((g) => ({ value: g.device_id, label: `${g.name} (${g.device_id})` }))} />
              </Form.Item>
            )}
            <Form.Item name="device_secret" label="重置认证密钥（留空则保持原密钥不变）">
              <Input.Password placeholder="如需重置一机一密密钥，在此输入新密钥" />
            </Form.Item>
            <Form.Item name="enabled" label="启用状态（禁用后 MQTT 登录鉴权将被拒绝）" valuePropName="checked">
              <Switch checkedChildren="已启用" unCheckedChildren="已禁用" />
            </Form.Item>
          </Form>
        )}
      </Drawer>

      {/* Single Register Modal */}
      <Modal title="注册设备" open={regOpen} onCancel={() => setRegOpen(false)} onOk={handleRegister} destroyOnClose>
        <Form form={regForm} layout="vertical" initialValues={{ project_id: projectId || projects[0]?.project_id }}>
          <Form.Item name="product_key" label="所属产品" rules={[{ required: true }]}>
            <Select options={products.map((p) => ({ value: p.product_key, label: `${p.name} (${p.node_type})` }))} />
          </Form.Item>
          <Form.Item name="project_id" label="所属项目空间" rules={[{ required: true }]}>
            <Select options={projects.map((p) => ({ value: p.project_id, label: p.name }))} />
          </Form.Item>
          <Form.Item name="device_key" label="设备标识 (device_key)" rules={[{ required: true }]}>
            <Input placeholder="例如：866123456789099" />
          </Form.Item>
          <Form.Item name="name" label="设备名称"><Input placeholder="例如：南区侦测站-3号" /></Form.Item>
          <Form.Item name="parent_device_id" label="所属边缘网关（子设备可选）">
            <Select allowClear options={gateways.map((g) => ({ value: g.device_id, label: `${g.name} (${g.device_id})` }))} />
          </Form.Item>
          <Form.Item name="device_secret" label="认证密钥 (device_secret)" rules={[{ required: true }]}>
            <Input placeholder="一机一密密钥" />
          </Form.Item>
        </Form>
      </Modal>

      {/* Batch Import Modal */}
      <Modal
        title="批量导入注册设备"
        open={batchOpen}
        width={620}
        onCancel={() => setBatchOpen(false)}
        footer={[
          batchResult && batchResult.created.length > 0 && (
            <Button
              key="export"
              icon={<DownloadOutlined />}
              onClick={() => {
                const header = 'device_id,mqtt_client_id,mqtt_username,device_secret,name\n';
                const body = batchResult.created
                  .map((c) => `${c.device_id},${c.device_id},${c.mqtt_username},${c.device_secret},${c.name}`)
                  .join('\n');
                downloadCsv('iot_device_credentials.csv', header + body + '\n');
              }}
            >
              导出新设备凭证 CSV
            </Button>
          ),
          <Button key="close" onClick={() => setBatchOpen(false)}>关闭</Button>,
          <Button key="ok" type="primary" loading={batchSubmitting} onClick={handleBatchSubmit}>开始批量导入</Button>
        ]}
        destroyOnClose
      >
        <Form form={batchForm} layout="vertical" initialValues={{ project_id: projectId || projects[0]?.project_id }}>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="product_key" label="目标产品" rules={[{ required: true }]} style={{ width: 270 }}>
              <Select options={products.map((p) => ({ value: p.product_key, label: `${p.name} (${p.node_type})` }))} />
            </Form.Item>
            <Form.Item name="project_id" label="目标项目空间" rules={[{ required: true }]} style={{ width: 270 }}>
              <Select options={projects.map((p) => ({ value: p.project_id, label: p.name }))} />
            </Form.Item>
          </Space>
          <Form.Item name="parent_device_id" label="归属边缘网关（子设备可选）">
            <Select allowClear options={gateways.map((g) => ({ value: g.device_id, label: `${g.name} (${g.device_id})` }))} />
          </Form.Item>
        </Form>

        <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 8 }}>
          <span>格式：<code>device_key,name,device_secret</code>（密钥留空自动生成）</span>
          <Space>
            <Button
              size="small"
              icon={<DownloadOutlined />}
              onClick={() => downloadCsv('devices_import_template.csv', 'device_key,name,device_secret\n866123456789101,东区侦测站-3号,\n866123456789102,东区侦测站-4号,custom_sec_02\n')}
            >
              下载模板
            </Button>
            <Upload
              accept=".csv,.txt"
              showUploadList={false}
              beforeUpload={(file) => {
                const reader = new FileReader();
                reader.onload = (e) => setBatchCsv(String(e.target?.result || ''));
                reader.readAsText(file, 'utf-8');
                return false;
              }}
            >
              <Button size="small" icon={<UploadOutlined />}>选择 CSV</Button>
            </Upload>
          </Space>
        </div>

        <Input.TextArea
          rows={5}
          value={batchCsv}
          onChange={(e) => setBatchCsv(e.target.value)}
          placeholder="每行一台设备：866123456789101,东区侦测站-3号,"
        />

        {batchResult && (
          <Alert
            style={{ marginTop: 12 }}
            type={batchResult.failed_count > 0 ? 'warning' : 'success'}
            message={`导入完成：成功 ${batchResult.success_count} 台，失败 ${batchResult.failed_count} 台`}
            description={
              batchResult.errors.length > 0
                ? batchResult.errors.slice(0, 5).map((e) => `第 ${e.row} 行 (${e.device_key || '-'}): ${e.err}`).join('；')
                : undefined
            }
          />
        )}
      </Modal>

      {/* Detail Drawer */}
      <Drawer
        title={activeDev ? `${activeDev.name || activeDev.device_key} (${activeDev.device_id})` : ''}
        width={620}
        open={!!activeDev}
        onClose={() => setActiveDev(null)}
      >
        {activeDev && (
          <Tabs
            items={[
              {
                key: 'shadow',
                label: '设备影子',
                children: (
                  <>
                    <p style={{ fontSize: 12, color: '#64748b' }}>
                      MQTT 凭证：<code>client_id={activeDev.device_id}</code> ·{' '}
                      <code>username={activeDev.product_key}&amp;{activeDev.device_key}</code>
                    </p>
                    <pre className="code-block">
                      {JSON.stringify(parseJsonField(activeDev.shadow_reported, {}), null, 2)}
                    </pre>
                  </>
                )
              },
              {
                key: 'debug',
                label: '远程指令调试',
                children:
                  activeTsl.services.length === 0 ? (
                    <Alert type="info" message="该产品物模型未定义可调用服务" />
                  ) : (
                    <Space direction="vertical" style={{ width: '100%' }}>
                      <Select
                        style={{ width: '100%' }}
                        value={dbgService}
                        onChange={setDbgService}
                        options={activeTsl.services.map((s) => ({ value: s.identifier, label: `${s.identifier} — ${s.name}` }))}
                      />
                      <Input.TextArea
                        rows={5}
                        value={dbgParams}
                        onChange={(e) => setDbgParams(e.target.value)}
                        style={{ fontFamily: 'ui-monospace, Menlo, Consolas, monospace' }}
                      />
                      <Button type="primary" loading={dbgLoading} onClick={handleInvoke}>
                        下发指令并等待回执
                      </Button>
                      {dbgReply && <pre className="code-block">{dbgReply}</pre>}
                    </Space>
                  )
              },
              ...(activeProd?.node_type === 'GATEWAY'
                ? [
                    {
                      key: 'subs',
                      label: `挂载子设备 (${subDevices.length})`,
                      children: (
                        <Table
                          rowKey="device_id"
                          size="small"
                          pagination={false}
                          dataSource={subDevices}
                          columns={[
                            { title: '子设备 ID', dataIndex: 'device_id', render: (v) => <code>{v}</code> },
                            { title: '名称', dataIndex: 'name' },
                            {
                              title: '状态',
                              dataIndex: 'online_status',
                              render: (v: boolean) => <Badge status={v ? 'success' : 'default'} text={v ? '在线' : '离线'} />
                            }
                          ]}
                        />
                      )
                    }
                  ]
                : [])
            ]}
          />
        )}
      </Drawer>
    </Card>
  );
}
