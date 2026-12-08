import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Checkbox,
  Drawer,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
  message
} from 'antd';
import { ArrowLeftOutlined, EyeOutlined, FilePdfOutlined, HistoryOutlined, PlusOutlined, RollbackOutlined, SaveOutlined } from '@ant-design/icons';
import { useNavigate, useParams } from 'react-router-dom';
import { productApi } from '@/api/product';
import { useRbacStore } from '@/stores/rbacStore';
import { exportTslAsPdf } from '@/utils/exportTslPdf';
import { formatDateTime } from '@/utils/formatTime';
import {
  parseJsonField,
  type EventSpec,
  type ParamSpec,
  type ProductItem,
  type PropertySpec,
  type ServiceSpec,
  type ThingModel,
  type TslVersionItem
} from '@/types/iot';

const EMPTY_TSL: ThingModel = { version: '1.0', properties: [], events: [], services: [] };

const suggestNextVersion = (current: string): string => {
  const cleaned = (current || '1.0').trim().replace(/^v/i, '');
  const parts = cleaned.split('.');
  if (parts.length >= 2 && /^\d+$/.test(parts[parts.length - 1])) {
    parts[parts.length - 1] = String(Number(parts[parts.length - 1]) + 1);
    return parts.join('.');
  }
  return `${cleaned}.1`;
};

const normalizeTsl = (raw?: ThingModel | string | null): ThingModel => {
  const parsed = parseJsonField<ThingModel>(raw, EMPTY_TSL);
  return {
    version: parsed.version || '1.0',
    properties: parsed.properties || [],
    events: parsed.events || [],
    services: parsed.services || []
  };
};

interface TslDiffSummary {
  added: string[];
  modified: string[];
  removed: string[];
  breakingWarnings: string[];
}

const diffTsl = (base: ThingModel, next: ThingModel): TslDiffSummary => {
  const added: string[] = [];
  const modified: string[] = [];
  const removed: string[] = [];
  const breakingWarnings: string[] = [];

  const checkSection = <T extends { identifier: string }>(
    label: string,
    oldList: T[],
    newList: T[],
    checkTypeChange?: (oldItem: T, newItem: T) => boolean
  ) => {
    const oldMap = new Map(oldList.map((i) => [i.identifier, i]));
    const newMap = new Map(newList.map((i) => [i.identifier, i]));
    for (const [id, item] of newMap) {
      const prev = oldMap.get(id);
      if (!prev) {
        added.push(`${label} ${id}`);
      } else if (JSON.stringify(prev) !== JSON.stringify(item)) {
        modified.push(`${label} ${id}`);
        if (checkTypeChange && checkTypeChange(prev, item)) {
          breakingWarnings.push(`${label} ${id} 修改了数据类型，可能影响老固件兼容`);
        }
      }
    }
    for (const id of oldMap.keys()) {
      if (!newMap.has(id)) {
        removed.push(`${label} ${id}`);
        breakingWarnings.push(`删除了已有${label} ${id}，可能影响老固件或下游消费`);
      }
    }
  };

  checkSection('属性', base.properties, next.properties, (a, b) => a.dataType !== b.dataType);
  checkSection('事件', base.events, next.events);
  checkSection('服务', base.services, next.services);

  return { added, modified, removed, breakingWarnings };
};

export default function TslDesignerPage() {
  const { productKey = '' } = useParams();
  const navigate = useNavigate();
  const hasPerm = useRbacStore((s) => s.hasPerm);

  const [product, setProduct] = useState<ProductItem | null>(null);
  const [publishedTsl, setPublishedTsl] = useState<ThingModel>(EMPTY_TSL);
  const [tsl, setTsl] = useState<ThingModel>(EMPTY_TSL);
  const [jsonText, setJsonText] = useState('');
  const [saving, setSaving] = useState(false);

  const [versions, setVersions] = useState<TslVersionItem[]>([]);
  const [versionsLoading, setVersionsLoading] = useState(false);
  const [historyDrawerOpen, setHistoryDrawerOpen] = useState(false);
  const [publishModalOpen, setPublishModalOpen] = useState(false);
  const [previewVersion, setPreviewVersion] = useState<TslVersionItem | null>(null);
  const [rollingBackVersion, setRollingBackVersion] = useState<string | null>(null);
  const [togglingStatusVersion, setTogglingStatusVersion] = useState<string | null>(null);
  const [publishForm] = Form.useForm();

  const [propModal, setPropModal] = useState(false);
  const [editingPropIdx, setEditingPropIdx] = useState<number | null>(null);
  const [eventModal, setEventModal] = useState(false);
  const [editingEventIdx, setEditingEventIdx] = useState<number | null>(null);
  const [svcModal, setSvcModal] = useState(false);
  const [editingSvcIdx, setEditingSvcIdx] = useState<number | null>(null);
  const [propForm] = Form.useForm();
  const [eventForm] = Form.useForm();
  const [svcForm] = Form.useForm();
  const propType = Form.useWatch('dataType', propForm);

  const loadData = useCallback(async () => {
    setVersionsLoading(true);
    try {
      const [list, verList] = await Promise.all([
        productApi.list(),
        productApi.listTslVersions(productKey).catch(() => [] as TslVersionItem[])
      ]);
      const found = (list || []).find((p) => p.product_key === productKey) || null;
      setProduct(found);
      const normalized = normalizeTsl(found?.thing_model);
      setPublishedTsl(normalized);
      setTsl(normalized);
      setJsonText(JSON.stringify(normalized, null, 2));
      setVersions(verList || []);
    } catch (e: unknown) {
      message.error((e as Error).message);
    } finally {
      setVersionsLoading(false);
    }
  }, [productKey]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const syncTsl = (next: ThingModel) => {
    setTsl(next);
    setJsonText(JSON.stringify(next, null, 2));
  };

  const diffSummary = useMemo(() => diffTsl(publishedTsl, tsl), [publishedTsl, tsl]);
  const hasUnsavedChanges =
    diffSummary.added.length > 0 || diffSummary.modified.length > 0 || diffSummary.removed.length > 0;

  const openPublishModal = () => {
    if (!hasPerm('product:write')) return message.error('当前身份缺少 product:write 权限');
    publishForm.setFieldsValue({
      version: suggestNextVersion(publishedTsl.version),
      release_notes: ''
    });
    setPublishModalOpen(true);
  };

  const handleConfirmPublish = async () => {
    const vals = await publishForm.validateFields();
    setSaving(true);
    try {
      const nextVersion = String(vals.version).trim();
      await productApi.publishTslVersion(productKey, {
        version: nextVersion,
        release_notes: vals.release_notes || '',
        thing_model: { ...tsl, version: nextVersion }
      });
      message.success(`物模型版本 v${nextVersion} 已发布`);
      setPublishModalOpen(false);
      await loadData();
    } catch (e: unknown) {
      message.error((e as Error).message);
    } finally {
      setSaving(false);
    }
  };

  const handleRollback = async (targetVersion: string) => {
    if (!hasPerm('product:write')) return message.error('当前身份缺少 product:write 权限');
    setRollingBackVersion(targetVersion);
    try {
      await productApi.rollbackTslVersion(productKey, targetVersion);
      message.success(`已回滚至版本 v${targetVersion}`);
      setHistoryDrawerOpen(false);
      await loadData();
    } catch (e: unknown) {
      message.error((e as Error).message);
    } finally {
      setRollingBackVersion(null);
    }
  };

  const handleToggleVersionStatus = async (targetVersion: string, nextStatus: 'ACTIVE' | 'DEPRECATED') => {
    if (!hasPerm('product:write')) return message.error('当前身份缺少 product:write 权限');
    setTogglingStatusVersion(targetVersion);
    try {
      await productApi.updateTslVersionStatus(productKey, targetVersion, nextStatus);
      message.success(nextStatus === 'DEPRECATED' ? `版本 v${targetVersion} 已停用` : `版本 v${targetVersion} 已重新启用`);
      await loadData();
    } catch (e: unknown) {
      message.error((e as Error).message);
    } finally {
      setTogglingStatusVersion(null);
    }
  };

  const handleExportPdf = (target?: TslVersionItem) => {
    try {
      if (target) {
        exportTslAsPdf({
          product,
          productKey,
          tsl: normalizeTsl(target.thing_model),
          releaseNotes: target.release_notes,
          publishedBy: target.published_by,
          publishedAt: target.created_at ? formatDateTime(target.created_at) : undefined
        });
        return;
      }
      const currentVer = versions.find((v) => v.is_current);
      exportTslAsPdf({
        product,
        productKey,
        tsl,
        releaseNotes: hasUnsavedChanges ? '当前为未发布草稿预览' : currentVer?.release_notes,
        publishedBy: hasUnsavedChanges ? undefined : currentVer?.published_by,
        publishedAt: !hasUnsavedChanges && currentVer?.created_at ? formatDateTime(currentVer.created_at) : undefined
      });
    } catch (e: unknown) {
      message.error((e as Error).message);
    }
  };

  const formatConstraint = (r: PropertySpec) =>
    r.dataType === 'struct' && r.specs?.length
      ? `结构体 (${r.specs.length} 个子字段)`
      : r.enumValues?.length
        ? `枚举 [${r.enumValues.join(', ')}]`
        : r.min != null || r.max != null
          ? `${r.min ?? '-∞'}..${r.max ?? '+∞'} ${r.unit || ''}`.trim()
          : r.unit || '-';

  const openAddProp = () => {
    setEditingPropIdx(null);
    propForm.resetFields();
    propForm.setFieldsValue({ dataType: 'int', accessMode: 'r', specs: [] });
    setPropModal(true);
  };

  const openEditProp = (prop: PropertySpec, idx: number) => {
    setEditingPropIdx(idx);
    propForm.resetFields();
    propForm.setFieldsValue({
      identifier: prop.identifier,
      name: prop.name,
      dataType: prop.dataType,
      accessMode: prop.accessMode || 'r',
      min: prop.min,
      max: prop.max,
      unit: prop.unit,
      enumText: prop.enumValues?.join(','),
      specs: (prop.specs || []).map((s) => ({
        identifier: s.identifier,
        name: s.name,
        dataType: s.dataType,
        unit: s.unit,
        constraint: s.enumValues?.length
          ? s.enumValues.join(',')
          : s.min != null || s.max != null
            ? `${s.min ?? ''}..${s.max ?? ''}`
            : ''
      }))
    });
    setPropModal(true);
  };

  const handleSaveProp = async () => {
    const v = await propForm.validateFields();
    const specs: PropertySpec[] | undefined =
      v.dataType === 'struct' && Array.isArray(v.specs) && v.specs.length > 0
        ? v.specs.map(
            (row: {
              identifier: string;
              name: string;
              dataType: PropertySpec['dataType'];
              unit?: string;
              constraint?: string;
            }) => {
              const sub: PropertySpec = {
                identifier: row.identifier.trim(),
                name: row.name.trim(),
                dataType: row.dataType,
                unit: row.unit?.trim() || undefined
              };
              const c = row.constraint?.trim() || '';
              if ((row.dataType === 'int' || row.dataType === 'long' || row.dataType === 'double') && c.includes('..')) {
                const [mn, mx] = c.split('..');
                if (mn !== '') sub.min = Number(mn);
                if (mx !== '') sub.max = Number(mx);
              } else if (row.dataType === 'enum' && c) {
                sub.enumValues = c
                  .split(',')
                  .map((s) => s.trim())
                  .filter(Boolean);
              }
              return sub;
            }
          )
        : undefined;

    const item: PropertySpec = {
      identifier: v.identifier.trim(),
      name: v.name.trim(),
      dataType: v.dataType,
      accessMode: v.accessMode,
      min: v.dataType === 'int' || v.dataType === 'long' || v.dataType === 'double' ? v.min : undefined,
      max: v.dataType === 'int' || v.dataType === 'long' || v.dataType === 'double' ? v.max : undefined,
      unit: v.dataType === 'int' || v.dataType === 'long' || v.dataType === 'double' ? v.unit?.trim() || undefined : undefined,
      enumValues:
        v.dataType === 'enum' && v.enumText
          ? v.enumText
              .split(',')
              .map((s: string) => s.trim())
              .filter(Boolean)
          : undefined,
      specs
    };

    const nextProps =
      editingPropIdx != null
        ? tsl.properties.map((p, i) => (i === editingPropIdx ? item : p))
        : [...tsl.properties, item];
    syncTsl({ ...tsl, properties: nextProps });
    setPropModal(false);
    setEditingPropIdx(null);
    propForm.resetFields();
  };

  const parseOutputRows = (
    rows: Array<{
      identifier: string;
      name: string;
      dataType: PropertySpec['dataType'];
      unit?: string;
      constraint?: string;
      specs?: PropertySpec[];
    }> = []
  ): PropertySpec[] | undefined => {
    if (!rows.length) return undefined;
    return rows.map((row) => {
      const sub: PropertySpec = {
        identifier: row.identifier.trim(),
        name: row.name.trim(),
        dataType: row.dataType,
        unit: row.unit?.trim() || undefined,
        specs: row.dataType === 'struct' ? row.specs : undefined
      };
      const c = row.constraint?.trim() || '';
      if ((row.dataType === 'int' || row.dataType === 'long' || row.dataType === 'double') && c.includes('..')) {
        const [mn, mx] = c.split('..');
        if (mn !== '') sub.min = Number(mn);
        if (mx !== '') sub.max = Number(mx);
      } else if (row.dataType === 'enum' && c) {
        sub.enumValues = c
          .split(',')
          .map((s) => s.trim())
          .filter(Boolean);
      }
      return sub;
    });
  };

  const toOutputRows = (list?: PropertySpec[]) =>
    (list || []).map((s) => ({
      identifier: s.identifier,
      name: s.name,
      dataType: s.dataType,
      unit: s.unit,
      specs: s.specs,
      constraint: s.enumValues?.length
        ? s.enumValues.join(',')
        : s.min != null || s.max != null
          ? `${s.min ?? ''}..${s.max ?? ''}`
          : ''
    }));

  const openAddEvent = () => {
    setEditingEventIdx(null);
    eventForm.resetFields();
    eventForm.setFieldsValue({ level: 'INFO', outputs: [] });
    setEventModal(true);
  };

  const openEditEvent = (ev: EventSpec, idx: number) => {
    setEditingEventIdx(idx);
    eventForm.resetFields();
    eventForm.setFieldsValue({
      identifier: ev.identifier,
      name: ev.name,
      level: ev.level,
      outputs: toOutputRows(ev.outputs)
    });
    setEventModal(true);
  };

  const handleSaveEvent = async () => {
    const v = await eventForm.validateFields();
    const item: EventSpec = {
      identifier: v.identifier.trim(),
      name: v.name.trim(),
      level: v.level,
      outputs: parseOutputRows(v.outputs)
    };
    const nextEvents =
      editingEventIdx != null
        ? tsl.events.map((e, i) => (i === editingEventIdx ? item : e))
        : [...tsl.events, item];
    syncTsl({ ...tsl, events: nextEvents });
    setEventModal(false);
    setEditingEventIdx(null);
    eventForm.resetFields();
  };

  const openAddService = () => {
    setEditingSvcIdx(null);
    svcForm.resetFields();
    svcForm.setFieldsValue({ inputs: [], outputs: [] });
    setSvcModal(true);
  };

  const openEditService = (svc: ServiceSpec, idx: number) => {
    setEditingSvcIdx(idx);
    svcForm.resetFields();
    svcForm.setFieldsValue({
      identifier: svc.identifier,
      name: svc.name,
      inputs: (svc.inputs || []).map((i) => ({
        identifier: i.identifier,
        dataType: i.dataType,
        required: !!i.required,
        constraint: i.enumValues?.length
          ? i.enumValues.join(',')
          : i.min != null || i.max != null
            ? `${i.min ?? ''}..${i.max ?? ''}`
            : ''
      })),
      outputs: toOutputRows(svc.outputs)
    });
    setSvcModal(true);
  };

  const handleSaveService = async () => {
    const v = await svcForm.validateFields();
    const inputs: ParamSpec[] = (v.inputs || []).map(
      (row: { identifier: string; dataType: ParamSpec['dataType']; required?: boolean; constraint?: string }) => {
        const param: ParamSpec = {
          identifier: row.identifier.trim(),
          dataType: row.dataType,
          required: !!row.required
        };
        const c = row.constraint?.trim() || '';
        if ((row.dataType === 'int' || row.dataType === 'long' || row.dataType === 'double') && c.includes('..')) {
          const [mn, mx] = c.split('..');
          if (mn !== '') param.min = Number(mn);
          if (mx !== '') param.max = Number(mx);
        } else if (row.dataType === 'enum' && c) {
          param.enumValues = c
            .split(',')
            .map((s) => s.trim())
            .filter(Boolean);
        }
        return param;
      }
    );
    const item: ServiceSpec = {
      identifier: v.identifier.trim(),
      name: v.name.trim(),
      inputs,
      outputs: parseOutputRows(v.outputs)
    };
    const nextSvcs =
      editingSvcIdx != null
        ? tsl.services.map((s, i) => (i === editingSvcIdx ? item : s))
        : [...tsl.services, item];
    syncTsl({ ...tsl, services: nextSvcs });
    setSvcModal(false);
    setEditingSvcIdx(null);
    svcForm.resetFields();
  };

  const renderSpecSubTable = (specs: PropertySpec[] = []) => (
    <Table
      size="small"
      rowKey="identifier"
      pagination={false}
      dataSource={specs}
      expandable={{
        rowExpandable: (sub) => sub.dataType === 'struct' && !!sub.specs?.length,
        expandedRowRender: (sub) => renderSpecSubTable(sub.specs)
      }}
      columns={[
        { title: '字段标识符', dataIndex: 'identifier', render: (v) => <code>{v}</code> },
        { title: '名称', dataIndex: 'name' },
        { title: '数据类型', dataIndex: 'dataType', render: (v) => <Tag>{v}</Tag> },
        { title: '约束 / 单位', render: (_, sub) => formatConstraint(sub) }
      ]}
    />
  );

  const applyJson = () => {
    try {
      const parsed = JSON.parse(jsonText);
      syncTsl({
        version: parsed.version || '1.0',
        properties: Array.isArray(parsed.properties) ? parsed.properties : [],
        events: Array.isArray(parsed.events) ? parsed.events : [],
        services: Array.isArray(parsed.services) ? parsed.services : []
      });
      message.success('已同步 JSON 到可视化设计器');
    } catch (e: unknown) {
      message.error('JSON 格式错误: ' + (e as Error).message);
    }
  };

  return (
    <Card
      title={
        <Space>
          <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/products')}>
            返回产品列表
          </Button>
          <span>{product?.name || productKey}</span>
          <code>{productKey}</code>
          {product && <Tag color="purple">{product.node_type}</Tag>}
          <Tag color="geekblue">当前版本 v{publishedTsl.version}</Tag>
          {hasUnsavedChanges && <Tag color="orange">有未发布修改</Tag>}
        </Space>
      }
      extra={
        <Space>
          <Button icon={<FilePdfOutlined />} onClick={() => handleExportPdf()}>
            导出 PDF
          </Button>
          <Button icon={<HistoryOutlined />} onClick={() => setHistoryDrawerOpen(true)}>
            版本历史 ({versions.length})
          </Button>
          <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={openPublishModal}>
            发布新版本
          </Button>
        </Space>
      }
    >
      <Tabs
        items={[
          {
            key: 'props',
            label: `属性定义 (${tsl.properties.length})`,
            children: (
              <>
                <div style={{ marginBottom: 12, textAlign: 'right' }}>
                  <Button type="primary" size="small" icon={<PlusOutlined />} onClick={openAddProp}>
                    添加属性
                  </Button>
                </div>
                <Table
                  rowKey="identifier"
                  dataSource={tsl.properties}
                  pagination={false}
                  expandable={{
                    rowExpandable: (r) => r.dataType === 'struct' && !!r.specs?.length,
                    expandedRowRender: (r) => (
                      <Table
                        size="small"
                        rowKey="identifier"
                        pagination={false}
                        dataSource={r.specs || []}
                        columns={[
                          { title: '子字段标识符', dataIndex: 'identifier', render: (v) => <code>{v}</code> },
                          { title: '名称', dataIndex: 'name' },
                          { title: '数据类型', dataIndex: 'dataType', render: (v) => <Tag>{v}</Tag> },
                          { title: '约束 / 单位', render: (_, sub) => formatConstraint(sub) }
                        ]}
                      />
                    )
                  }}
                  columns={[
                    { title: '标识符', dataIndex: 'identifier', render: (v) => <code>{v}</code> },
                    { title: '名称', dataIndex: 'name' },
                    { title: '数据类型', dataIndex: 'dataType', render: (v) => <Tag color="blue">{v}</Tag> },
                    { title: '读写', dataIndex: 'accessMode', render: (v) => v || 'r' },
                    {
                      title: '约束 / 单位',
                      render: (_, r) => formatConstraint(r)
                    },
                    {
                      title: '操作',
                      render: (_, r, idx) => (
                        <Space>
                          <Button size="small" onClick={() => openEditProp(r, idx)}>
                            编辑
                          </Button>
                          <Button
                            danger
                            size="small"
                            onClick={() =>
                              syncTsl({ ...tsl, properties: tsl.properties.filter((_, i) => i !== idx) })
                            }
                          >
                            删除
                          </Button>
                        </Space>
                      )
                    }
                  ]}
                />
              </>
            )
          },
          {
            key: 'events',
            label: `事件定义 (${tsl.events.length})`,
            children: (
              <>
                <div style={{ marginBottom: 12, textAlign: 'right' }}>
                  <Button type="primary" size="small" icon={<PlusOutlined />} onClick={openAddEvent}>
                    添加事件
                  </Button>
                </div>
                <Table
                  rowKey="identifier"
                  dataSource={tsl.events}
                  pagination={false}
                  expandable={{
                    rowExpandable: (r) => !!r.outputs?.length,
                    expandedRowRender: (r) => renderSpecSubTable(r.outputs)
                  }}
                  columns={[
                    { title: '标识符', dataIndex: 'identifier', render: (v) => <code>{v}</code> },
                    { title: '名称', dataIndex: 'name' },
                    {
                      title: '级别',
                      dataIndex: 'level',
                      render: (v: string) => <Tag color={v === 'ERROR' ? 'red' : v === 'WARN' ? 'orange' : 'blue'}>{v}</Tag>
                    },
                    {
                      title: '输出数据结构 (outputs)',
                      render: (_, r) => (r.outputs?.length ? `${r.outputs.length} 个字段（展开查看）` : '-')
                    },
                    {
                      title: '操作',
                      render: (_, r, idx) => (
                        <Space>
                          <Button size="small" onClick={() => openEditEvent(r, idx)}>
                            编辑
                          </Button>
                          <Button
                            danger
                            size="small"
                            onClick={() => syncTsl({ ...tsl, events: tsl.events.filter((_, i) => i !== idx) })}
                          >
                            删除
                          </Button>
                        </Space>
                      )
                    }
                  ]}
                />
              </>
            )
          },
          {
            key: 'services',
            label: `服务 / 指令 (${tsl.services.length})`,
            children: (
              <>
                <div style={{ marginBottom: 12, textAlign: 'right' }}>
                  <Button type="primary" size="small" icon={<PlusOutlined />} onClick={openAddService}>
                    添加服务
                  </Button>
                </div>
                <Table
                  rowKey="identifier"
                  dataSource={tsl.services}
                  pagination={false}
                  expandable={{
                    rowExpandable: (r) => !!r.outputs?.length,
                    expandedRowRender: (r) => renderSpecSubTable(r.outputs)
                  }}
                  columns={[
                    { title: '标识符', dataIndex: 'identifier', render: (v) => <code>{v}</code> },
                    { title: '名称', dataIndex: 'name' },
                    {
                      title: '入参约束 (inputs)',
                      render: (_, r) =>
                        (r.inputs || [])
                          .map(
                            (i) =>
                              `${i.identifier}:${i.dataType}${i.required ? '*' : ''}${i.min != null ? `[${i.min}..${i.max}]` : ''}${i.enumValues ? `{${i.enumValues.join('/')}}` : ''}`
                          )
                          .join(', ') || '无入参'
                    },
                    {
                      title: '回执结构 (outputs)',
                      render: (_, r) => (r.outputs?.length ? `${r.outputs.length} 个字段（展开查看）` : '-')
                    },
                    {
                      title: '操作',
                      render: (_, r, idx) => (
                        <Space>
                          <Button size="small" onClick={() => openEditService(r, idx)}>
                            编辑
                          </Button>
                          <Button
                            danger
                            size="small"
                            onClick={() => syncTsl({ ...tsl, services: tsl.services.filter((_, i) => i !== idx) })}
                          >
                            删除
                          </Button>
                        </Space>
                      )
                    }
                  ]}
                />
              </>
            )
          },
          {
            key: 'json',
            label: 'TSL JSON 源码',
            children: (
              <>
                <div style={{ marginBottom: 10, textAlign: 'right' }}>
                  <Button type="primary" size="small" onClick={applyJson}>
                    应用 JSON 到设计器
                  </Button>
                </div>
                <Input.TextArea
                  rows={16}
                  value={jsonText}
                  onChange={(e) => setJsonText(e.target.value)}
                  style={{ fontFamily: 'ui-monospace, Menlo, Consolas, monospace', fontSize: 12 }}
                />
              </>
            )
          }
        ]}
      />

      {/* Add / Edit Property Drawer */}
      <Drawer
        title={editingPropIdx != null ? '编辑物模型属性' : '添加物模型属性'}
        open={propModal}
        width={propType === 'struct' ? 760 : 560}
        onClose={() => {
          setPropModal(false);
          setEditingPropIdx(null);
        }}
        destroyOnClose
        footer={
          <Space style={{ display: 'flex', justifyContent: 'flex-end' }}>
            <Button
              onClick={() => {
                setPropModal(false);
                setEditingPropIdx(null);
              }}
            >
              取消
            </Button>
            <Button type="primary" onClick={handleSaveProp}>
              确定保存
            </Button>
          </Space>
        }
      >
        <Form form={propForm} layout="vertical" initialValues={{ dataType: 'int', accessMode: 'r' }}>
          <Form.Item name="identifier" label="标识符" rules={[{ required: true }]}><Input placeholder="如 gps" /></Form.Item>
          <Form.Item name="name" label="属性名称" rules={[{ required: true }]}><Input placeholder="如 设备自身GPS定位" /></Form.Item>
          <Form.Item name="dataType" label="数据类型" rules={[{ required: true }]}>
            <Select options={['int', 'long', 'double', 'string', 'bool', 'enum', 'struct', 'array'].map((v) => ({ value: v, label: v }))} />
          </Form.Item>
          <Form.Item name="accessMode" label="读写模式">
            <Select options={[{ value: 'r', label: '只读 (r)' }, { value: 'rw', label: '读写 (rw)' }]} />
          </Form.Item>
          {(propType === 'int' || propType === 'long' || propType === 'double') && (
            <Space style={{ width: '100%' }}>
              <Form.Item name="min" label="最小值"><InputNumber /></Form.Item>
              <Form.Item name="max" label="最大值"><InputNumber /></Form.Item>
              <Form.Item name="unit" label="单位"><Input placeholder="ms / ℃" /></Form.Item>
            </Space>
          )}
          {propType === 'enum' && (
            <Form.Item name="enumText" label="枚举允许值（逗号分隔）"><Input placeholder="dhcp,static" /></Form.Item>
          )}
          {propType === 'struct' && (
            <Form.List name="specs">
              {(fields, { add, remove }) => (
                <>
                  <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 8 }}>
                    <span>结构体子字段定义 (specs)</span>
                    <Button size="small" onClick={() => add({ dataType: 'double' })}>+ 添加子字段</Button>
                  </div>
                  {fields.map(({ key, name }) => (
                    <Space key={key} style={{ display: 'flex', marginBottom: 8 }} align="baseline">
                      <Form.Item name={[name, 'identifier']} rules={[{ required: true, message: '必填' }]}>
                        <Input placeholder="标识符 如 lat" style={{ width: 135 }} />
                      </Form.Item>
                      <Form.Item name={[name, 'name']} rules={[{ required: true, message: '必填' }]}>
                        <Input placeholder="名称 如 纬度" style={{ width: 140 }} />
                      </Form.Item>
                      <Form.Item name={[name, 'dataType']} rules={[{ required: true }]}>
                        <Select
                          style={{ width: 96 }}
                          options={['int', 'long', 'double', 'string', 'bool', 'enum'].map((v) => ({ value: v, label: v }))}
                        />
                      </Form.Item>
                      <Form.Item name={[name, 'constraint']}>
                        <Input placeholder="-90..90 或 a,b" style={{ width: 130 }} />
                      </Form.Item>
                      <Form.Item name={[name, 'unit']}>
                        <Input placeholder="单位" style={{ width: 68 }} />
                      </Form.Item>
                      <Button danger size="small" onClick={() => remove(name)}>删</Button>
                    </Space>
                  ))}
                </>
              )}
            </Form.List>
          )}
        </Form>
      </Drawer>

      {/* Add / Edit Event Drawer */}
      <Drawer
        title={editingEventIdx != null ? '编辑物模型事件' : '添加物模型事件'}
        open={eventModal}
        width={760}
        onClose={() => {
          setEventModal(false);
          setEditingEventIdx(null);
        }}
        destroyOnClose
        footer={
          <Space style={{ display: 'flex', justifyContent: 'flex-end' }}>
            <Button
              onClick={() => {
                setEventModal(false);
                setEditingEventIdx(null);
              }}
            >
              取消
            </Button>
            <Button type="primary" onClick={handleSaveEvent}>
              确定保存
            </Button>
          </Space>
        }
      >
        <Form form={eventForm} layout="vertical" initialValues={{ level: 'INFO' }}>
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="identifier" label="标识符" rules={[{ required: true }]}><Input placeholder="如 rid_detected" /></Form.Item>
            <Form.Item name="name" label="事件名称" rules={[{ required: true }]}><Input placeholder="如 无人机RID侦测事件" /></Form.Item>
            <Form.Item name="level" label="级别" rules={[{ required: true }]}>
              <Select style={{ width: 110 }} options={['INFO', 'WARN', 'ERROR'].map((v) => ({ value: v, label: v }))} />
            </Form.Item>
          </Space>
          <Form.List name="outputs">
            {(fields, { add, remove }) => (
              <>
                <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 8 }}>
                  <span>事件输出字段定义 (outputs)</span>
                  <Button size="small" onClick={() => add({ dataType: 'string' })}>+ 添加输出字段</Button>
                </div>
                {fields.map(({ key, name }) => (
                  <Space key={key} style={{ display: 'flex', marginBottom: 8 }} align="baseline">
                    <Form.Item name={[name, 'identifier']} rules={[{ required: true, message: '必填' }]}><Input placeholder="标识符" style={{ width: 135 }} /></Form.Item>
                    <Form.Item name={[name, 'name']} rules={[{ required: true, message: '必填' }]}><Input placeholder="字段名称" style={{ width: 140 }} /></Form.Item>
                    <Form.Item name={[name, 'dataType']} rules={[{ required: true }]}>
                      <Select style={{ width: 96 }} options={['int', 'long', 'double', 'string', 'bool', 'enum', 'struct', 'array'].map((v) => ({ value: v, label: v }))} />
                    </Form.Item>
                    <Form.Item name={[name, 'constraint']}><Input placeholder="0..100 或 a,b" style={{ width: 130 }} /></Form.Item>
                    <Form.Item name={[name, 'unit']}><Input placeholder="单位" style={{ width: 68 }} /></Form.Item>
                    <Button danger size="small" onClick={() => remove(name)}>删</Button>
                  </Space>
                ))}
              </>
            )}
          </Form.List>
        </Form>
      </Drawer>

      {/* Add / Edit Service Drawer */}
      <Drawer
        title={editingSvcIdx != null ? '编辑物模型服务' : '添加物模型服务'}
        open={svcModal}
        width={760}
        onClose={() => {
          setSvcModal(false);
          setEditingSvcIdx(null);
        }}
        destroyOnClose
        footer={
          <Space style={{ display: 'flex', justifyContent: 'flex-end' }}>
            <Button
              onClick={() => {
                setSvcModal(false);
                setEditingSvcIdx(null);
              }}
            >
              取消
            </Button>
            <Button type="primary" onClick={handleSaveService}>
              确定保存
            </Button>
          </Space>
        }
      >
        <Form form={svcForm} layout="vertical">
          <Space style={{ display: 'flex' }} align="start">
            <Form.Item name="identifier" label="服务标识符" rules={[{ required: true }]}><Input placeholder="如 ota_notify" /></Form.Item>
            <Form.Item name="name" label="服务名称" rules={[{ required: true }]}><Input placeholder="如 下发固件版本升级通知" /></Form.Item>
          </Space>
          <Form.List name="inputs">
            {(fields, { add, remove }) => (
              <>
                <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 8 }}>
                  <span>入参定义 (inputs)</span>
                  <Button size="small" onClick={() => add({ dataType: 'int', required: true })}>+ 添加入参</Button>
                </div>
                {fields.map(({ key, name }) => (
                  <Space key={key} style={{ display: 'flex', marginBottom: 8 }} align="baseline">
                    <Form.Item name={[name, 'identifier']} rules={[{ required: true }]}><Input placeholder="参数名" style={{ width: 135 }} /></Form.Item>
                    <Form.Item name={[name, 'dataType']} rules={[{ required: true }]}>
                      <Select style={{ width: 96 }} options={['int', 'long', 'double', 'string', 'bool', 'enum', 'array'].map((v) => ({ value: v, label: v }))} />
                    </Form.Item>
                    <Form.Item name={[name, 'required']} valuePropName="checked"><Checkbox>必填</Checkbox></Form.Item>
                    <Form.Item name={[name, 'constraint']}><Input placeholder="100..600 或 a,b" style={{ width: 165 }} /></Form.Item>
                    <Button danger size="small" onClick={() => remove(name)}>删</Button>
                  </Space>
                ))}
              </>
            )}
          </Form.List>
          <Form.List name="outputs">
            {(fields, { add, remove }) => (
              <>
                <div style={{ display: 'flex', justifyContent: 'space-between', margin: '16px 0 8px' }}>
                  <span>回执出参定义 (outputs)</span>
                  <Button size="small" onClick={() => add({ dataType: 'string' })}>+ 添加出参</Button>
                </div>
                {fields.map(({ key, name }) => (
                  <Space key={key} style={{ display: 'flex', marginBottom: 8 }} align="baseline">
                    <Form.Item name={[name, 'identifier']} rules={[{ required: true, message: '必填' }]}><Input placeholder="标识符" style={{ width: 135 }} /></Form.Item>
                    <Form.Item name={[name, 'name']} rules={[{ required: true, message: '必填' }]}><Input placeholder="字段名称" style={{ width: 140 }} /></Form.Item>
                    <Form.Item name={[name, 'dataType']} rules={[{ required: true }]}>
                      <Select style={{ width: 96 }} options={['int', 'long', 'double', 'string', 'bool', 'enum', 'struct', 'array'].map((v) => ({ value: v, label: v }))} />
                    </Form.Item>
                    <Form.Item name={[name, 'constraint']}><Input placeholder="约束" style={{ width: 130 }} /></Form.Item>
                    <Form.Item name={[name, 'unit']}><Input placeholder="单位" style={{ width: 68 }} /></Form.Item>
                    <Button danger size="small" onClick={() => remove(name)}>删</Button>
                  </Space>
                ))}
              </>
            )}
          </Form.List>
        </Form>
      </Drawer>

      <Modal
        title="发布物模型新版本"
        open={publishModalOpen}
        onCancel={() => setPublishModalOpen(false)}
        onOk={handleConfirmPublish}
        confirmLoading={saving}
        okText="确认发布"
        width={560}
      >
        <Form form={publishForm} layout="vertical">
          <Form.Item
            name="version"
            label="新版本号"
            extra={`当前线上生效版本为 v${publishedTsl.version}，建议按语义化版本递增（如 1.1、2.0）`}
            rules={[{ required: true, message: '请输入新版本号' }]}
          >
            <Input placeholder="例如 1.1" />
          </Form.Item>
          <Form.Item name="release_notes" label="变更说明">
            <Input.TextArea rows={3} placeholder="简要说明本次物模型新增或调整的内容" />
          </Form.Item>
        </Form>

        {diffSummary.breakingWarnings.length > 0 && (
          <Alert
            type="warning"
            showIcon
            style={{ marginBottom: 12 }}
            message="检测到潜在破坏性变更（可能影响老固件兼容）"
            description={
              <ul style={{ margin: '4px 0 0', paddingLeft: 18 }}>
                {diffSummary.breakingWarnings.map((w) => (
                  <li key={w}>{w}</li>
                ))}
              </ul>
            }
          />
        )}

        <Alert
          type={hasUnsavedChanges ? 'info' : 'warning'}
          message={hasUnsavedChanges ? '本次变更摘要' : '当前内容与线上生效版本一致（仍可发布快照）'}
          description={
            hasUnsavedChanges ? (
              <Space direction="vertical" size={4} style={{ width: '100%' }}>
                {diffSummary.added.length > 0 && (
                  <div>
                    <Tag color="green">新增</Tag> {diffSummary.added.join('、')}
                  </div>
                )}
                {diffSummary.modified.length > 0 && (
                  <div>
                    <Tag color="blue">修改</Tag> {diffSummary.modified.join('、')}
                  </div>
                )}
                {diffSummary.removed.length > 0 && (
                  <div>
                    <Tag color="red">删除</Tag> {diffSummary.removed.join('、')}
                  </div>
                )}
              </Space>
            ) : undefined
          }
        />
      </Modal>

      <Drawer
        title={`物模型版本历史 · ${product?.name || productKey}`}
        open={historyDrawerOpen}
        onClose={() => setHistoryDrawerOpen(false)}
        width={840}
      >
        <Table
          size="small"
          rowKey="version_id"
          loading={versionsLoading}
          dataSource={versions}
          pagination={false}
          columns={[
            {
              title: '版本号',
              dataIndex: 'version',
              width: 170,
              render: (v: string, r: TslVersionItem) => (
                <Space size={6}>
                  <code style={r.status === 'DEPRECATED' ? { color: '#8c8c8c', textDecoration: 'line-through' } : undefined}>
                    v{v}
                  </code>
                  {r.is_current && <Tag color="green">当前生效</Tag>}
                  {!r.is_current && r.status === 'DEPRECATED' && <Tag color="default">已停用</Tag>}
                </Space>
              )
            },
            {
              title: '能力概览',
              width: 170,
              render: (_, r: TslVersionItem) => {
                const snap = normalizeTsl(r.thing_model);
                return `属性 ${snap.properties.length} · 事件 ${snap.events.length} · 服务 ${snap.services.length}`;
              }
            },
            {
              title: '变更说明',
              dataIndex: 'release_notes',
              render: (v: string) => v || '-'
            },
            {
              title: '发布人 / 时间',
              width: 175,
              render: (_, r: TslVersionItem) => (
                <div style={{ fontSize: 12 }}>
                  <div>{r.published_by || 'system'}</div>
                  <div style={{ color: '#8c8c8c' }}>
                    {formatDateTime(r.created_at)}
                  </div>
                </div>
              )
            },
            {
              title: '操作',
              width: 260,
              render: (_, r: TslVersionItem) => {
                const isDeprecated = r.status === 'DEPRECATED';
                return (
                  <Space size={4}>
                    <Button size="small" icon={<EyeOutlined />} onClick={() => setPreviewVersion(r)}>
                      查看
                    </Button>
                    <Button size="small" icon={<FilePdfOutlined />} onClick={() => handleExportPdf(r)}>
                      PDF
                    </Button>
                    {!r.is_current && !isDeprecated && (
                      <Popconfirm
                        title={`确认回滚到 v${r.version}？`}
                        description="回滚后产品线上生效物模型将立即切换为该版本快照。"
                        onConfirm={() => handleRollback(r.version)}
                      >
                        <Button
                          size="small"
                          icon={<RollbackOutlined />}
                          loading={rollingBackVersion === r.version}
                        >
                          回滚
                        </Button>
                      </Popconfirm>
                    )}
                    {!r.is_current && !isDeprecated && (
                      <Popconfirm
                        title={`确认停用老版本 v${r.version}？`}
                        description="停用后仍保留历史快照，但将禁止回滚到该版本。"
                        onConfirm={() => handleToggleVersionStatus(r.version, 'DEPRECATED')}
                      >
                        <Button
                          size="small"
                          danger
                          loading={togglingStatusVersion === r.version}
                        >
                          停用
                        </Button>
                      </Popconfirm>
                    )}
                    {!r.is_current && isDeprecated && (
                      <Popconfirm
                        title={`确认重新启用 v${r.version}？`}
                        description="重新启用后可再次回滚至该版本。"
                        onConfirm={() => handleToggleVersionStatus(r.version, 'ACTIVE')}
                      >
                        <Button
                          size="small"
                          loading={togglingStatusVersion === r.version}
                        >
                          启用
                        </Button>
                      </Popconfirm>
                    )}
                  </Space>
                );
              }
            }
          ]}
        />
      </Drawer>

      <Modal
        title={previewVersion ? `版本快照 · v${previewVersion.version}` : '版本快照'}
        open={!!previewVersion}
        onCancel={() => setPreviewVersion(null)}
        footer={[
          previewVersion && (
            <Button key="pdf" icon={<FilePdfOutlined />} onClick={() => handleExportPdf(previewVersion)}>
              导出此版本 PDF
            </Button>
          ),
          <Button key="close" onClick={() => setPreviewVersion(null)}>
            关闭
          </Button>
        ]}
        width={720}
      >
        {previewVersion && (
          <>
            <div style={{ marginBottom: 12, color: '#595959' }}>
              发布说明：{previewVersion.release_notes || '无'} · 发布人：{previewVersion.published_by} · 发布时间：
              {formatDateTime(previewVersion.created_at)}
            </div>
            <Input.TextArea
              readOnly
              rows={20}
              style={{ fontFamily: 'monospace', fontSize: 12 }}
              value={JSON.stringify(normalizeTsl(previewVersion.thing_model), null, 2)}
            />
          </>
        )}
      </Modal>
    </Card>
  );
}
