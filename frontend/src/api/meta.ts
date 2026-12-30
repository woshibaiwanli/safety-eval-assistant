import { request } from './http';
import type { Dictionaries } from '@/types';

export interface AiConfigResponse {
  aiMode: string;
}

export function fetchDictionaries(): Promise<Partial<Dictionaries>> {
  return request<Partial<Dictionaries>>({ url: '/api/meta/dictionaries', method: 'GET' });
}

export function fetchAiConfig(): Promise<AiConfigResponse> {
  return request<AiConfigResponse>({ url: '/api/system/ai-config', method: 'GET' });
}
