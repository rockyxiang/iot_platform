import { http } from './request';
import type { ForwardRuleItem } from '@/types/iot';

export const ruleApi = {
  list: () => http.get<never, ForwardRuleItem[]>('/rules'),
  create: (payload: {
    rule_id: string;
    name: string;
    project_id?: string | null;
    product_key: string;
    message_type: string;
    event_id: string;
    target_type: 'WEBHOOK' | 'REDIS_STREAM';
    target_config: Record<string, unknown>;
  }) => http.post<never, { ok: boolean; rule_id: string }>('/rules', payload),
  remove: (ruleId: string) =>
    http.delete<never, { ok: boolean; rule_id: string }>(`/rules/${encodeURIComponent(ruleId)}`)
};
