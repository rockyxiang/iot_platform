import { useEffect, useState } from 'react';
import { Button, Card, Table, Tag } from 'antd';
import { useNavigate } from 'react-router-dom';
import { useScopeStore } from '@/stores/scopeStore';
import { productApi } from '@/api/product';
import { deviceApi } from '@/api/device';
import { ruleApi } from '@/api/rule';
import { auditApi } from '@/api/audit';
import { formatDateTime } from '@/utils/formatTime';
import type { DeviceItem, EventLogItem, ForwardRuleItem, ProductItem } from '@/types/iot';

export default function DashboardPage() {
  const navigate = useNavigate();
  const { tenantId, projectId } = useScopeStore();
  const [products, setProducts] = useState<ProductItem[]>([]);
  const [devices, setDevices] = useState<DeviceItem[]>([]);
  const [rules, setRules] = useState<ForwardRuleItem[]>([]);
  const [events, setEvents] = useState<EventLogItem[]>([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    setLoading(true);
    Promise.all([
      productApi.list().catch(() => []),
      deviceApi.listPage({ page: 1, pageSize: 200 }).catch(() => ({ items: [], total: 0, page: 1, page_size: 200 })),
      ruleApi.list().catch(() => []),
      auditApi.listEvents({ limit: 8 }).catch(() => [])
    ])
      .then(([p, dPage, r, e]) => {
        setProducts(p || []);
        setDevices(dPage?.items || []);
        setRules(r || []);
        setEvents(e || []);
      })
      .finally(() => setLoading(false));
  }, [tenantId, projectId]);

  const gwCount = products.filter((p) => p.node_type === 'GATEWAY').length;
  const subCount = products.filter((p) => p.node_type === 'SUB_DEVICE').length;
  const onlineCount = devices.filter((d) => d.online_status).length;
  const onlineRate = devices.length ? Math.round((onlineCount * 100) / devices.length) : 0;
  const activeRules = rules.filter((r) => r.enabled).length;
  const errorEvents = events.filter((e) => e.event_level === 'ERROR').length;

  return (
    <div>
      {/* 1:1 对齐原型 4 张 KPI 卡片 */}
      <div className="kpi-grid">
        <div className="kpi-card">
          <div className="kpi-label">产品模型数 (Products)</div>
          <div className="kpi-val">{products.length}</div>
          <div className="kpi-sub">
            含网关 {gwCount} · 子设备 {subCount}
          </div>
        </div>

        <div className="kpi-card">
          <div className="kpi-label">在线设备 / 总设备</div>
          <div className="kpi-val" style={{ color: '#16a34a' }}>
            {onlineCount}{' '}
            <span style={{ fontSize: 16, color: '#64748b', fontWeight: 600 }}>/ {devices.length}</span>
          </div>
          <div className="kpi-sub">在线率 {onlineRate}%</div>
        </div>

        <div className="kpi-card">
          <div className="kpi-label">活跃数据转发规则</div>
          <div className="kpi-val" style={{ color: '#7c3aed' }}>
            {activeRules}
          </div>
          <div className="kpi-sub">支持 Webhook 与 Redis Stream</div>
        </div>

        <div className="kpi-card">
          <div className="kpi-label">近期事件记录</div>
          <div className="kpi-val" style={{ color: '#2563eb' }}>
            {events.length}
          </div>
          <div className="kpi-sub">异常告警 {errorEvents} 条</div>
        </div>
      </div>

      {/* 1:1 对齐原型左右双栏：吞吐趋势图 + 最新平台事件流 */}
      <div className="dash-grid-2">
        <Card
          title="近 12 小时标准物模型消息吞吐量 (条/小时)"
          extra={<Tag color="cyan">边缘已过滤无效脏数据 ~62%</Tag>}
        >
          <svg viewBox="0 0 640 210" style={{ width: '100%', height: 'auto', display: 'block' }}>
            <defs>
              <linearGradient id="areaGrad" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor="#3b82f6" stopOpacity="0.28" />
                <stop offset="100%" stopColor="#3b82f6" stopOpacity="0.02" />
              </linearGradient>
            </defs>
            <g stroke="#e2e8f0" strokeWidth="1">
              <line x1="40" y1="20" x2="620" y2="20" />
              <line x1="40" y1="65" x2="620" y2="65" />
              <line x1="40" y1="110" x2="620" y2="110" />
              <line x1="40" y1="155" x2="620" y2="155" />
            </g>
            <g fontSize="10.5" fill="#64748b">
              <text x="8" y="24">12k</text>
              <text x="14" y="69">8k</text>
              <text x="14" y="114">4k</text>
              <text x="20" y="159">0</text>
            </g>
            <path
              d="M 50 132 L 102 115 L 154 122 L 206 88 L 258 64 L 310 78 L 362 52 L 414 44 L 466 66 L 518 48 L 570 36 L 610 42 L 610 155 L 50 155 Z"
              fill="url(#areaGrad)"
            />
            <polyline
              fill="none"
              stroke="#2563eb"
              strokeWidth="2.5"
              points="50,132 102,115 154,122 206,88 258,64 310,78 362,52 414,44 466,66 518,48 570,36 610,42"
            />
            <g fill="#2563eb">
              <circle cx="258" cy="64" r="3.5" />
              <circle cx="414" cy="44" r="3.5" />
              <circle cx="570" cy="36" r="3.5" />
            </g>
            <g fontSize="10.5" fill="#64748b" textAnchor="middle">
              <text x="50" y="178">13:00</text>
              <text x="154" y="178">15:00</text>
              <text x="258" y="178">17:00</text>
              <text x="362" y="178">19:00</text>
              <text x="466" y="178">21:00</text>
              <text x="570" y="178">23:00</text>
            </g>
          </svg>
        </Card>

        <Card
          title="最新平台事件流"
          extra={
            <Button size="small" onClick={() => navigate('/logs')}>
              查看全部
            </Button>
          }
          bodyStyle={{ padding: 0 }}
        >
          <Table
            rowKey={(r, i) => `${r.ts}-${r.device_key}-${i}`}
            loading={loading}
            dataSource={events.slice(0, 6)}
            pagination={false}
            size="small"
            columns={[
              { title: '时间', dataIndex: 'ts', width: 170, render: (v: string) => formatDateTime(v) },
              { title: '设备', dataIndex: 'device_key', render: (v) => <code>{v}</code> },
              { title: '事件', dataIndex: 'event_id', render: (v) => <code>{v}</code> },
              {
                title: '级别',
                dataIndex: 'event_level',
                render: (v: string) => (
                  <Tag color={v === 'ERROR' ? 'red' : v === 'WARN' ? 'orange' : 'blue'}>{v}</Tag>
                )
              }
            ]}
          />
        </Card>
      </div>
    </div>
  );
}
