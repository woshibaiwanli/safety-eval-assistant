import { ref } from 'vue';
import { defineStore } from 'pinia';
import { fetchAiConfig, fetchDictionaries } from '@/api/meta';
import type { AiMode } from '@/utils/aiMode';
import { normalizeAiMode } from '@/utils/aiMode';
import type { DictionaryItem, Dictionaries } from '@/types';

/** 字典内置最小镜像：接口失败时仅作 M1 展示兜底，不代表权威数据 */
const FALLBACK_DICTIONARIES: Dictionaries = {
  issueStates: [
    { code: 'DRAFT', label: '草稿' },
    { code: 'PENDING_FACTS', label: '待补充' },
    { code: 'AI_GENERATED', label: 'AI 已生成' },
    { code: 'PENDING_REVIEW', label: '待复核' },
    { code: 'CONFIRMED', label: '已确认' },
    { code: 'REJECTED', label: '已驳回' },
    { code: 'VOIDED', label: '已作废' },
  ],
  scoreStates: [],
  aiStatuses: [
    { code: 'GENERATED_DRAFT', label: 'AI 生成·未经复核' },
    { code: 'INSUFFICIENT_EVIDENCE', label: '证据不足·未生成' },
    { code: 'NOT_GENERATED', label: '未生成' },
  ],
  levels: [],
  fieldSources: [],
  purposes: [],
  degradeReasons: [],
  suggestedActions: [],
  timeLimits: [],
};

const DICTIONARY_KEYS: (keyof Dictionaries)[] = [
  'issueStates',
  'scoreStates',
  'aiStatuses',
  'levels',
  'fieldSources',
  'purposes',
  'degradeReasons',
  'suggestedActions',
  'timeLimits',
];

function normalizeItems(value: unknown): DictionaryItem[] {
  if (!Array.isArray(value)) {
    return [];
  }
  const list: DictionaryItem[] = [];
  for (const item of value) {
    if (typeof item === 'object' && item !== null) {
      const record = item as Record<string, unknown>;
      const code = typeof record.code === 'string' ? record.code : '';
      const label = typeof record.label === 'string' ? record.label : code;
      if (code) {
        list.push({ code, label });
      }
    }
  }
  return list;
}

function mergeDictionaries(incoming: Partial<Dictionaries> | null | undefined): Dictionaries {
  const merged: Dictionaries = { ...FALLBACK_DICTIONARIES };
  if (!incoming) {
    return merged;
  }
  for (const key of DICTIONARY_KEYS) {
    const items = normalizeItems(incoming[key]);
    merged[key] = items.length > 0 ? items : FALLBACK_DICTIONARIES[key];
  }
  return merged;
}

export const useMetaStore = defineStore('meta', () => {
  const dictionaries = ref<Dictionaries>({ ...FALLBACK_DICTIONARIES });
  const dictionariesLoaded = ref(false);
  /** 取不到配置时保持 STUB：宁可多提示“仅流程验证”，也不静默假装真实模型 */
  const aiMode = ref<AiMode>('STUB');
  const aiModeLoaded = ref(false);

  let inflight: Promise<void> | null = null;

  async function doLoad(): Promise<void> {
    const [dictResult, aiResult] = await Promise.allSettled([fetchDictionaries(), fetchAiConfig()]);
    if (dictResult.status === 'fulfilled') {
      dictionaries.value = mergeDictionaries(dictResult.value);
      dictionariesLoaded.value = true;
    } else {
      console.warn('[meta] 字典加载失败，使用内置最小镜像', dictResult.reason);
    }
    if (aiResult.status === 'fulfilled') {
      aiMode.value = normalizeAiMode(aiResult.value?.aiMode);
      aiModeLoaded.value = true;
    } else {
      console.warn('[meta] AI 运行模式加载失败，按 STUB 处理', aiResult.reason);
    }
  }

  /** 启动时并行拉字典与 AI 配置，单个失败不阻断另一个 */
  function loadMeta(): Promise<void> {
    if (inflight) {
      return inflight;
    }
    inflight = doLoad().finally(() => {
      inflight = null;
    });
    return inflight;
  }

  return { dictionaries, dictionariesLoaded, aiMode, aiModeLoaded, loadMeta };
});
