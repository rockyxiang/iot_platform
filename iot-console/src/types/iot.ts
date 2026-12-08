export interface PageResult<T> {
  items: T[];
  total: number;
  page: number;
  page_size: number;
}

export interface ProjectItem {
  project_id: string;
  tenant_id: string;
  name: string;
  description?: string;
  created_at?: string;
}

export interface PropertySpec {
  identifier: string;
  name: string;
  dataType: 'int' | 'long' | 'double' | 'string' | 'bool' | 'enum' | 'struct' | 'array';
  accessMode?: 'r' | 'rw';
  min?: number;
  max?: number;
  unit?: string;
  enumValues?: string[];
  specs?: PropertySpec[];
}

export interface EventSpec {
  identifier: string;
  name: string;
  level: 'INFO' | 'WARN' | 'ERROR';
  outputs?: PropertySpec[];
}

export interface ParamSpec {
  identifier: string;
  dataType: 'int' | 'long' | 'double' | 'string' | 'bool' | 'enum' | 'struct' | 'array';
  required?: boolean;
  min?: number;
  max?: number;
  enumValues?: string[];
}

export interface ServiceSpec {
  identifier: string;
  name: string;
  inputs: ParamSpec[];
  outputs?: PropertySpec[];
}

export interface ThingModel {
  version: string;
  properties: PropertySpec[];
  events: EventSpec[];
  services: ServiceSpec[];
}

export interface TslVersionItem {
  version_id: number;
  product_key: string;
  version: string;
  status: 'ACTIVE' | 'DEPRECATED';
  release_notes: string;
  published_by: string;
  is_current: boolean;
  thing_model: ThingModel | string;
  created_at?: string;
}

export interface ProductItem {
  product_key: string;
  tenant_id: string;
  name: string;
  node_type: 'DIRECT' | 'GATEWAY' | 'SUB_DEVICE';
  thing_model: ThingModel | string;
  description?: string;
  created_at?: string;
}

export interface DeviceItem {
  device_id: string;
  tenant_id: string;
  project_id: string;
  product_key: string;
  device_key: string;
  parent_device_id?: string | null;
  name?: string;
  enabled?: boolean;
  online_status: boolean;
  last_seen_at?: string;
  shadow_reported?: Record<string, unknown> | string;
  tags?: Record<string, unknown> | string;
}

export interface BatchRegisterResponse {
  ok: boolean;
  total: number;
  success_count: number;
  failed_count: number;
  created: Array<{
    device_id: string;
    device_key: string;
    name: string;
    mqtt_username: string;
    device_secret: string;
  }>;
  errors: Array<{
    row: number;
    device_key?: string;
    err: string;
  }>;
}

export interface ForwardRuleItem {
  rule_id: string;
  tenant_id: string;
  project_id?: string | null;
  name: string;
  product_key: string;
  message_type: 'PROPERTY' | 'EVENT' | 'STATUS' | '*';
  event_id: string;
  target_type: 'WEBHOOK' | 'REDIS_STREAM';
  target_config: Record<string, unknown> | string;
  enabled: boolean;
  created_at?: string;
}

export interface EventLogItem {
  ts: string;
  tenant_id: string;
  project_id: string;
  product_key: string;
  device_key: string;
  event_id: string;
  event_level: 'INFO' | 'WARN' | 'ERROR';
  payload: Record<string, unknown> | string;
}

export interface ServiceLogItem {
  req_id: string;
  tenant_id: string;
  project_id: string;
  product_key: string;
  device_key: string;
  service_id: string;
  input_params?: Record<string, unknown> | string;
  output_result?: Record<string, unknown> | string;
  status: 'PENDING' | 'SUCCESS' | 'FAILED' | 'TIMEOUT';
  latency_ms?: number;
  created_at: string;
  replied_at?: string;
}

export function parseJsonField<T>(value: T | string | undefined | null, fallback: T): T {
  if (value == null) return fallback;
  if (typeof value === 'string') {
    try {
      return JSON.parse(value) as T;
    } catch {
      return fallback;
    }
  }
  return value;
}
