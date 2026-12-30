import { onScopeDispose, ref, type Ref } from 'vue';
import { getJob } from '@/api/jobs';
import { isApiError } from '@/api/http';
import { isJobTerminal } from '@/utils/job';
import type { Job } from '@/types/job';

export interface JobPollingOptions {
  /** 首次轮询间隔，默认 1000ms */
  intervalMs?: number;
  /** 最大轮询间隔，默认 5000ms */
  maxIntervalMs?: number;
  /** 退避系数，默认 1.5 */
  factor?: number;
  onUpdate?: (job: Job) => void;
  onFinished?: (job: Job) => void;
  /** 轮询失败回调；404/403 会停止轮询，其余错误按退避继续 */
  onError?: (err: unknown) => void;
}

export interface JobPollingController {
  job: Ref<Job | null>;
  polling: Ref<boolean>;
  pollError: Ref<unknown>;
  start: (initial: Job | string) => void;
  stop: () => void;
}

/**
 * 任务轮询：1s 起，每次成功后间隔 ×1.5 退避，封顶 5s；进入终态（SUCCEEDED/PARTIAL/FAILED/CANCELLED）立即停止。
 * 组件卸载（effect scope 销毁）时自动停止，避免泄漏定时器。
 */
export function useJobPolling(options: JobPollingOptions = {}): JobPollingController {
  const intervalMs = options.intervalMs ?? 1000;
  const maxIntervalMs = options.maxIntervalMs ?? 5000;
  const factor = options.factor ?? 1.5;

  const job = ref<Job | null>(null);
  const polling = ref(false);
  const pollError = ref<unknown>(null);

  let timer: ReturnType<typeof setTimeout> | null = null;
  // 用递增令牌作废过期的定时器/在途请求，防止 stop 后旧回调回写状态
  let token = 0;

  function clearTimer(): void {
    if (timer !== null) {
      clearTimeout(timer);
      timer = null;
    }
  }

  function stop(): void {
    token += 1;
    clearTimer();
    polling.value = false;
  }

  function schedule(jobId: string, myToken: number, delay: number): void {
    clearTimer();
    if (myToken !== token) {
      return;
    }
    timer = setTimeout(() => {
      void tick(jobId, myToken, delay);
    }, delay);
  }

  async function tick(jobId: string, myToken: number, delay: number): Promise<void> {
    if (myToken !== token) {
      return;
    }
    const nextDelay = Math.min(maxIntervalMs, Math.round(delay * factor));
    try {
      const latest = await getJob(jobId);
      if (myToken !== token) {
        return;
      }
      job.value = latest;
      pollError.value = null;
      options.onUpdate?.(latest);
      if (isJobTerminal(latest.state)) {
        polling.value = false;
        options.onFinished?.(latest);
        return;
      }
      schedule(jobId, myToken, nextDelay);
    } catch (err) {
      if (myToken !== token) {
        return;
      }
      pollError.value = err;
      options.onError?.(err);
      // 任务不存在/无权访问不必再等：直接停止；其余（网络抖动、5xx）退避重试
      if (isApiError(err) && (err.status === 404 || err.status === 403 || err.status === 401)) {
        polling.value = false;
        return;
      }
      schedule(jobId, myToken, nextDelay);
    }
  }

  function start(initial: Job | string): void {
    stop();
    const myToken = token;
    pollError.value = null;
    if (typeof initial === 'string') {
      job.value = null;
      polling.value = true;
      schedule(initial, myToken, intervalMs);
      return;
    }
    job.value = initial;
    if (isJobTerminal(initial.state)) {
      polling.value = false;
      options.onFinished?.(initial);
      return;
    }
    polling.value = true;
    schedule(initial.jobId, myToken, intervalMs);
  }

  onScopeDispose(() => {
    stop();
  });

  return { job, polling, pollError, start, stop };
}
