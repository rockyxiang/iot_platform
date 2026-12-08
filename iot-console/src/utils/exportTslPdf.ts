import type { EventSpec, ParamSpec, ProductItem, PropertySpec, ServiceSpec, ThingModel } from '@/types/iot';
import { formatDateTime } from '@/utils/formatTime';

interface ExportTslPdfOptions {
  product: ProductItem | null;
  productKey: string;
  tsl: ThingModel;
  releaseNotes?: string;
  publishedBy?: string;
  publishedAt?: string;
}

const escapeHtml = (val: unknown): string =>
  String(val ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');

const formatConstraint = (spec: {
  dataType?: string;
  min?: number;
  max?: number;
  unit?: string;
  enumValues?: string[];
  specs?: PropertySpec[];
}): string => {
  if (spec.dataType === 'struct' && spec.specs?.length) {
    return `结构体 (${spec.specs.length} 个子字段)`;
  }
  const parts: string[] = [];
  if (spec.enumValues?.length) {
    parts.push(`枚举 [${spec.enumValues.join(' / ')}]`);
  }
  if (spec.min != null || spec.max != null) {
    parts.push(`${spec.min ?? '-∞'} ~ ${spec.max ?? '+∞'}`);
  }
  if (spec.unit) {
    parts.push(`单位: ${spec.unit}`);
  }
  return parts.length ? parts.join('；') : '-';
};

const sampleValueForSpec = (spec: {
  identifier: string;
  dataType: string;
  min?: number;
  enumValues?: string[];
  specs?: PropertySpec[];
}): unknown => {
  if (spec.dataType === 'struct') {
    const obj: Record<string, unknown> = {};
    for (const child of spec.specs || []) {
      obj[child.identifier] = sampleValueForSpec(child);
    }
    return obj;
  }
  if (spec.dataType === 'enum' && spec.enumValues?.length) {
    return spec.enumValues[0];
  }
  if (spec.dataType === 'bool') return true;
  if (spec.dataType === 'int' || spec.dataType === 'long') {
    if (spec.identifier.includes('time_ms')) return 1795424807000;
    return spec.min != null ? Math.max(0, Math.ceil(spec.min)) : 1;
  }
  if (spec.dataType === 'double') {
    if (spec.identifier.includes('lat')) return 22.7499338;
    if (spec.identifier.includes('lon')) return 113.8866923;
    return spec.min != null ? Math.max(0, spec.min) : 0.0;
  }
  if (spec.dataType === 'array') return ['item1'];
  return `sample_${spec.identifier}`;
};

const renderPropertyRows = (specs: PropertySpec[], prefix = '', depth = 0): string => {
  const rows: string[] = [];
  for (const p of specs) {
    const fullId = prefix ? `${prefix}.${p.identifier}` : p.identifier;
    const indentStyle = depth > 0 ? `padding-left:${depth * 16 + 8}px;color:#4b5563;` : '';
    const accessLabel = depth > 0 ? '-' : p.accessMode === 'rw' ? '读写 (rw)' : '只读 (r)';
    rows.push(`
      <tr>
        <td style="${indentStyle}"><code>${escapeHtml(fullId)}</code></td>
        <td>${escapeHtml(p.name || '-')}</td>
        <td><span class="badge">${escapeHtml(p.dataType)}</span></td>
        <td>${escapeHtml(accessLabel)}</td>
        <td>${escapeHtml(formatConstraint(p))}</td>
      </tr>
    `);
    if (p.dataType === 'struct' && p.specs?.length) {
      rows.push(renderPropertyRows(p.specs, fullId, depth + 1));
    }
  }
  return rows.join('');
};

const renderOutputRows = (specs: PropertySpec[], prefix = '', depth = 0): string => {
  const rows: string[] = [];
  for (const p of specs) {
    const fullId = prefix ? `${prefix}.${p.identifier}` : p.identifier;
    const indentStyle = depth > 0 ? `padding-left:${depth * 16 + 8}px;color:#4b5563;` : '';
    rows.push(`
      <tr>
        <td style="${indentStyle}"><code>${escapeHtml(fullId)}</code></td>
        <td>${escapeHtml(p.name || '-')}</td>
        <td><span class="badge">${escapeHtml(p.dataType)}</span></td>
        <td>${escapeHtml(formatConstraint(p))}</td>
      </tr>
    `);
    if (p.dataType === 'struct' && p.specs?.length) {
      rows.push(renderOutputRows(p.specs, fullId, depth + 1));
    }
  }
  return rows.join('');
};

const renderParamRows = (params: ParamSpec[]): string =>
  params
    .map(
      (p) => `
      <tr>
        <td><code>${escapeHtml(p.identifier)}</code></td>
        <td><span class="badge">${escapeHtml(p.dataType)}</span></td>
        <td>${p.required ? '<span class="req">必填</span>' : '可选'}</td>
        <td>${escapeHtml(formatConstraint(p))}</td>
      </tr>
    `
    )
    .join('');

const renderEventSection = (ev: EventSpec, idx: number, pk: string): string => {
  const sampleParams: Record<string, unknown> = {};
  for (const out of ev.outputs || []) {
    sampleParams[out.identifier] = sampleValueForSpec(out);
  }
  const sampleJson = JSON.stringify({ level: ev.level || 'INFO', params: sampleParams }, null, 2);
  const levelClass = ev.level === 'ERROR' ? 'badge-err' : ev.level === 'WARN' ? 'badge-warn' : 'badge-info';

  return `
    <div class="block">
      <h3>3.${idx + 1} ${escapeHtml(ev.name || ev.identifier)} <code>${escapeHtml(ev.identifier)}</code> <span class="badge ${levelClass}">${escapeHtml(ev.level || 'INFO')}</span></h3>
      <p class="topic-line">上报 Topic：<code>sys/${escapeHtml(pk)}/{deviceKey}/thing/event/${escapeHtml(ev.identifier)}/post</code></p>
      ${
        ev.outputs?.length
          ? `
            <table>
              <thead>
                <tr><th style="width:26%">字段标识符</th><th style="width:24%">名称</th><th style="width:14%">类型</th><th>约束 / 单位</th></tr>
              </thead>
              <tbody>${renderOutputRows(ev.outputs)}</tbody>
            </table>
          `
          : '<p class="muted">无输出字段定义</p>'
      }
      <details open>
        <summary>上报报文示例</summary>
        <pre><code>${escapeHtml(sampleJson)}</code></pre>
      </details>
    </div>
  `;
};

const renderServiceSection = (svc: ServiceSpec, idx: number, pk: string): string => {
  const sampleInputs: Record<string, unknown> = {};
  for (const inp of svc.inputs || []) {
    sampleInputs[inp.identifier] = sampleValueForSpec(inp);
  }
  const sampleInvoke = JSON.stringify(
    { req_id: `req-${svc.identifier}-001`, service: svc.identifier, params: sampleInputs },
    null,
    2
  );
  const sampleReplyObj: Record<string, unknown> = { req_id: `req-${svc.identifier}-001`, ok: true };
  for (const out of svc.outputs || []) {
    sampleReplyObj[out.identifier] = sampleValueForSpec(out);
  }
  const sampleReply = JSON.stringify(sampleReplyObj, null, 2);

  return `
    <div class="block">
      <h3>4.${idx + 1} ${escapeHtml(svc.name || svc.identifier)} <code>${escapeHtml(svc.identifier)}</code></h3>
      <p class="topic-line">下发 Topic：<code>sys/${escapeHtml(pk)}/{deviceKey}/thing/service/${escapeHtml(svc.identifier)}/invoke</code></p>
      <p class="topic-line">回执 Topic：<code>sys/${escapeHtml(pk)}/{deviceKey}/thing/service/${escapeHtml(svc.identifier)}/reply</code></p>
      <h4>输入参数 (inputs)</h4>
      ${
        svc.inputs?.length
          ? `
            <table>
              <thead>
                <tr><th style="width:26%">参数标识符</th><th style="width:16%">类型</th><th style="width:14%">是否必填</th><th>约束 / 枚举</th></tr>
              </thead>
              <tbody>${renderParamRows(svc.inputs)}</tbody>
            </table>
          `
          : '<p class="muted">无输入参数（params 为空对象 {}）</p>'
      }
      <h4>回执出参 (outputs)</h4>
      ${
        svc.outputs?.length
          ? `
            <table>
              <thead>
                <tr><th style="width:26%">字段标识符</th><th style="width:24%">名称</th><th style="width:14%">类型</th><th>约束 / 单位</th></tr>
              </thead>
              <tbody>${renderOutputRows(svc.outputs)}</tbody>
            </table>
          `
          : '<p class="muted">仅返回通用回执字段 req_id、ok</p>'
      }
      <div class="two-col">
        <div>
          <div class="code-title">下发示例</div>
          <pre><code>${escapeHtml(sampleInvoke)}</code></pre>
        </div>
        <div>
          <div class="code-title">回执示例</div>
          <pre><code>${escapeHtml(sampleReply)}</code></pre>
        </div>
      </div>
    </div>
  `;
};

const buildHtmlDocument = (opts: ExportTslPdfOptions): string => {
  const { product, productKey, tsl, releaseNotes, publishedBy, publishedAt } = opts;
  const prodName = product?.name || productKey;
  const nodeType = product?.node_type || 'DIRECT';
  const version = tsl.version || '1.0';
  const exportTime = formatDateTime(new Date());

  const samplePropObj: Record<string, unknown> = {};
  for (const p of (tsl.properties || []).slice(0, 3)) {
    samplePropObj[p.identifier] = sampleValueForSpec(p);
  }
  const propSampleJson = JSON.stringify({ params: samplePropObj }, null, 2);

  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <title>${escapeHtml(prodName)} - 物模型规范文档 v${escapeHtml(version)}</title>
  <style>
    @page {
      size: A4;
      margin: 16mm 14mm;
    }
    * { box-sizing: border-box; }
    body {
      font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", "Helvetica Neue", Arial, sans-serif;
      color: #1f2937;
      font-size: 12px;
      line-height: 1.6;
      margin: 0;
      padding: 0;
      background: #fff;
    }
    .header {
      border-bottom: 2px solid #1677ff;
      padding-bottom: 12px;
      margin-bottom: 18px;
    }
    .header h1 {
      margin: 0 0 6px;
      font-size: 20px;
      color: #111827;
    }
    .meta-grid {
      display: flex;
      flex-wrap: wrap;
      gap: 8px 18px;
      font-size: 11.5px;
      color: #4b5563;
    }
    .meta-grid strong { color: #111827; }
    .release-box {
      margin-top: 8px;
      padding: 6px 10px;
      background: #f0f5ff;
      border-left: 3px solid #1677ff;
      font-size: 11.5px;
    }
    h2 {
      font-size: 15px;
      color: #1677ff;
      border-left: 4px solid #1677ff;
      padding-left: 8px;
      margin: 20px 0 10px;
      page-break-after: avoid;
    }
    h3 {
      font-size: 13px;
      color: #111827;
      margin: 14px 0 6px;
      page-break-after: avoid;
    }
    h4 {
      font-size: 12px;
      color: #374151;
      margin: 8px 0 4px;
      page-break-after: avoid;
    }
    p { margin: 4px 0 8px; }
    .topic-line {
      font-size: 11.5px;
      color: #374151;
      margin: 2px 0 6px;
    }
    .muted { color: #6b7280; font-style: italic; }
    code {
      font-family: "SFMono-Regular", Menlo, Consolas, monospace;
      background: #f3f4f6;
      padding: 1px 4px;
      border-radius: 3px;
      font-size: 11px;
      color: #1f2937;
    }
    pre {
      background: #f8fafc;
      border: 1px solid #e5e7eb;
      border-radius: 4px;
      padding: 8px 10px;
      margin: 4px 0 10px;
      overflow-x: auto;
      white-space: pre-wrap;
      word-break: break-all;
      page-break-inside: avoid;
    }
    pre code {
      background: transparent;
      padding: 0;
      font-size: 10.5px;
      line-height: 1.45;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      margin: 6px 0 12px;
      font-size: 11.5px;
    }
    th, td {
      border: 1px solid #d1d5db;
      padding: 5px 8px;
      text-align: left;
      vertical-align: top;
    }
    th {
      background: #f3f4f6;
      font-weight: 600;
      color: #111827;
    }
    tr { page-break-inside: avoid; }
    .block {
      margin-bottom: 14px;
      page-break-inside: avoid;
    }
    .badge {
      display: inline-block;
      padding: 0 6px;
      border-radius: 3px;
      font-size: 10.5px;
      background: #e5e7eb;
      color: #374151;
      font-weight: 500;
    }
    .badge-info { background: #e6f4ff; color: #0958d9; }
    .badge-warn { background: #fff7e6; color: #d46b08; }
    .badge-err { background: #fff1f0; color: #cf1322; }
    .req { color: #cf1322; font-weight: 600; }
    .two-col {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 10px;
      page-break-inside: avoid;
    }
    .code-title {
      font-size: 11px;
      font-weight: 600;
      color: #4b5563;
      margin-bottom: 2px;
    }
    summary {
      font-size: 11px;
      font-weight: 600;
      color: #4b5563;
      cursor: default;
      list-style: none;
    }
    .full-json {
      page-break-before: always;
    }
    .full-json pre {
      page-break-inside: auto;
    }
  </style>
</head>
<body>
  <div class="header">
    <h1>${escapeHtml(prodName)} · 标准物模型定义文档（TSL v${escapeHtml(version)}）</h1>
    <div class="meta-grid">
      <span><strong>产品标识：</strong><code>${escapeHtml(productKey)}</code></span>
      <span><strong>节点类型：</strong>${escapeHtml(nodeType)}</span>
      <span><strong>物模型版本：</strong>v${escapeHtml(version)}</span>
      <span><strong>能力统计：</strong>属性 ${tsl.properties.length} · 事件 ${tsl.events.length} · 服务 ${tsl.services.length}</span>
      <span><strong>导出时间：</strong>${escapeHtml(exportTime)}</span>
      ${publishedBy ? `<span><strong>发布人：</strong>${escapeHtml(publishedBy)}</span>` : ''}
      ${publishedAt ? `<span><strong>发布时间：</strong>${escapeHtml(publishedAt)}</span>` : ''}
    </div>
    ${releaseNotes ? `<div class="release-box"><strong>版本说明：</strong>${escapeHtml(releaseNotes)}</div>` : ''}
  </div>

  <h2>1. MQTT 接入认证与标准 Topic 规范</h2>
  <p>设备采用一机一密认证：<code>client_id = ${escapeHtml(productKey)}:{deviceKey}</code>，<code>username = ${escapeHtml(productKey)}&amp;{deviceKey}</code>，<code>password = {device_secret}</code>。</p>
  <table>
    <thead>
      <tr><th style="width:14%">方向</th><th style="width:18%">能力类型</th><th>MQTT Topic</th><th style="width:10%">QoS</th></tr>
    </thead>
    <tbody>
      <tr><td>设备 → 云端</td><td>属性上报（支持增量）</td><td><code>sys/${escapeHtml(productKey)}/{deviceKey}/thing/property/post</code></td><td>1</td></tr>
      <tr><td>设备 → 云端</td><td>事件上报</td><td><code>sys/${escapeHtml(productKey)}/{deviceKey}/thing/event/{eventId}/post</code></td><td>0 / 1</td></tr>
      <tr><td>设备 → 云端</td><td>在线状态 / LWT</td><td><code>sys/${escapeHtml(productKey)}/{deviceKey}/thing/status</code></td><td>1</td></tr>
      <tr><td>云端 → 设备</td><td>服务下发</td><td><code>sys/${escapeHtml(productKey)}/{deviceKey}/thing/service/{serviceId}/invoke</code></td><td>1</td></tr>
      <tr><td>设备 → 云端</td><td>服务回执</td><td><code>sys/${escapeHtml(productKey)}/{deviceKey}/thing/service/{serviceId}/reply</code></td><td>1</td></tr>
    </tbody>
  </table>

  <h2>2. 属性定义（Properties，共 ${tsl.properties.length} 项）</h2>
  <p>属性描述设备自身持续状态与配置，支持按需增量上报，云端自动合并设备影子并写入时序日志。</p>
  ${
    tsl.properties.length
      ? `
        <table>
          <thead>
            <tr><th style="width:26%">标识符</th><th style="width:22%">名称</th><th style="width:12%">类型</th><th style="width:12%">读写</th><th>约束 / 单位</th></tr>
          </thead>
          <tbody>${renderPropertyRows(tsl.properties)}</tbody>
        </table>
        <div class="block">
          <div class="code-title">属性上报 JSON 示例（增量上报，仅传需更新字段）</div>
          <pre><code>${escapeHtml(propSampleJson)}</code></pre>
        </div>
      `
      : '<p class="muted">暂无属性定义</p>'
  }

  <h2>3. 事件定义（Events，共 ${tsl.events.length} 项）</h2>
  ${
    tsl.events.length
      ? tsl.events.map((ev, i) => renderEventSection(ev, i, productKey)).join('')
      : '<p class="muted">暂无事件定义</p>'
  }

  <h2>4. 服务定义（Services，共 ${tsl.services.length} 项）</h2>
  ${
    tsl.services.length
      ? tsl.services.map((svc, i) => renderServiceSection(svc, i, productKey)).join('')
      : '<p class="muted">暂无服务定义</p>'
  }

  <div class="full-json">
    <h2>5. 完整可导入 TSL JSON（v${escapeHtml(version)}）</h2>
    <pre><code>${escapeHtml(JSON.stringify(tsl, null, 2))}</code></pre>
  </div>
</body>
</html>`;
};

/**
 * 通过隐藏 iframe 触发浏览器原生矢量打印（在系统打印对话框选择「另存为 PDF」即可获得高清可选中文本 PDF）
 */
export function exportTslAsPdf(options: ExportTslPdfOptions): void {
  const html = buildHtmlDocument(options);
  const iframe = document.createElement('iframe');
  iframe.style.position = 'fixed';
  iframe.style.right = '0';
  iframe.style.bottom = '0';
  iframe.style.width = '0';
  iframe.style.height = '0';
  iframe.style.border = '0';
  document.body.appendChild(iframe);

  const doc = iframe.contentDocument || iframe.contentWindow?.document;
  if (!doc || !iframe.contentWindow) {
    document.body.removeChild(iframe);
    throw new Error('浏览器当前环境不支持导出 PDF');
  }

  const prevTitle = document.title;
  const pdfFileTitle = `${options.productKey}_TSL_v${options.tsl.version || '1.0'}`;

  doc.open();
  doc.write(html);
  doc.close();

  const cleanup = () => {
    document.title = prevTitle;
    if (iframe.parentNode) {
      iframe.parentNode.removeChild(iframe);
    }
  };

  setTimeout(() => {
    try {
      document.title = pdfFileTitle;
      iframe.contentWindow?.focus();
      iframe.contentWindow?.print();
    } finally {
      setTimeout(cleanup, 1000);
    }
  }, 150);
}
