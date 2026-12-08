import { useEffect, useState } from 'react';
import { Card, Select, Table, Tabs, Tag, message } from 'antd';
import { auditApi } from '@/api/audit';
import { useScopeStore } from '@/stores/scopeStore';
import { formatDateTime } from '@/utils/formatTime';
import type { EventLogItem, ServiceLogItem } from '@/types/iot';

export default function AuditLogsPage() {
  const { tenantId, projectId } = useScopeStore();
  const [level, setLevel] = useState<string>('');
  const [events, setEvents] = useState<EventLogItem[]>([]);
  const [serviceLogs, setServiceLogs] = useState<ServiceLogItem[]>([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    setLoading(true);
    Promise.all([
      auditApi.listEvents({ level: level || undefined, limit: 100 }),
      auditApi.listServiceLogs({ limit: 100 })
    ])
      .then(([e, s]) => {
        setEvents(e || []);
        setServiceLogs(s || []);
      })
      .catch((err) => message.error(err.message))
      .finally(() => setLoading(false));
  }, [tenantId, projectId, level]);

  return (
    <Card>
      <Tabs
        items={[
          {
            key: 'events',
            label: '通用事件日志',
            children: (
              <>
                <div style={{ marginBottom: 12 }}>
                  <Select
                    style={{ width: 150 }}
                    value={level}
                    onChange={setLevel}
                    options={[
                      { value: '', label: '全部级别' },
                      { value: 'INFO', label: 'INFO' },
                      { value: 'WARN', label: 'WARN' },
                      { value: 'ERROR', label: 'ERROR' }
                    ]}
                  />
                </div>
                <Table
                  rowKey={(r, i) => `${r.ts}-${r.device_key}-${i}`}
                  loading={loading}
                  dataSource={events}
                  columns={[
                    { title: '时间', dataIndex: 'ts', width: 175, render: (v: string) => formatDateTime(v) },
                    { title: '项目空间', dataIndex: 'project_id', width: 140, render: (v) => <code>{v}</code> },
                    { title: '产品 / 设备', width: 220, render: (_, r) => <><code>{r.product_key}</code> / <strong>{r.device_key}</strong></> },
                    { title: '事件 ID', dataIndex: 'event_id', width: 140, render: (v) => <code>{v}</code> },
                    {
                      title: '级别',
                      dataIndex: 'event_level',
                      width: 85,
                      render: (v: string) => <Tag color={v === 'ERROR' ? 'red' : v === 'WARN' ? 'orange' : 'blue'}>{v}</Tag>
                    },
                    {
                      title: 'Payload',
                      dataIndex: 'payload',
                      render: (v) => (
                        <div
                          style={{
                            fontSize: 12,
                            fontFamily: 'monospace',
                            whiteSpace: 'pre-wrap',
                            wordBreak: 'break-all',
                            overflowWrap: 'anywhere',
                            lineHeight: 1.5
                          }}
                        >
                          {typeof v === 'string' ? v : JSON.stringify(v)}
                        </div>
                      )
                    }
                  ]}
                />
              </>
            )
          },
          {
            key: 'services',
            label: '指令下发审计',
            children: (
              <Table
                rowKey="req_id"
                loading={loading}
                dataSource={serviceLogs}
                columns={[
                  { title: '时间', dataIndex: 'created_at', width: 180, render: (v: string) => formatDateTime(v) },
                  { title: 'req_id', dataIndex: 'req_id', render: (v) => <code>{v}</code> },
                  { title: '目标设备', render: (_, r) => <code>{r.product_key}:{r.device_key}</code> },
                  { title: '服务 ID', dataIndex: 'service_id', render: (v) => <code>{v}</code> },
                  {
                    title: '状态',
                    dataIndex: 'status',
                    render: (v: string) => (
                      <Tag color={v === 'SUCCESS' ? 'green' : v === 'TIMEOUT' ? 'orange' : 'red'}>{v}</Tag>
                    )
                  },
                  { title: '耗时', dataIndex: 'latency_ms', render: (v) => (v != null ? `${v} ms` : '-') }
                ]}
              />
            )
          }
        ]}
      />
    </Card>
  );
}
