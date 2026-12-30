import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { effectScope } from 'vue';
import type { Job, JobState } from '@/types/job';
import { ApiError } from '@/api/http';

const getJobMock = vi.fn();

vi.mock('@/api/jobs', () => ({
  getJob: (...args: unknown[]) => getJobMock(...args),
}));

import { useJobPolling, type JobPollingController } from './useJobPolling';

function makeJob(state: JobState, patch: Partial<Job> = {}): Job {
  return {
    jobId: '9',
    type: 'KB_PARSE',
    state,
    progressDone: 0,
    progressTotal: 100,
    attempt: 1,
    maxAttempts: 3,
    errorCode: null,
    errorMessage: null,
    cancelRequested: false,
    result: null,
    createdAt: null,
    startedAt: null,
    finishedAt: null,
    ...patch,
  };
}

function deferred<T>(): { promise: Promise<T>; resolve: (value: T) => void } {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

describe('useJobPolling', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    getJobMock.mockReset();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('1s 起按 1.5 倍退避并封顶 5s，终态后停止轮询并回调 onFinished', async () => {
    const scope = effectScope();
    const states: string[] = [];
    const progresses: number[] = [];
    const finished: Job[] = [];
    let controller!: JobPollingController;
    scope.run(() => {
      controller = useJobPolling({
        onUpdate: (job) => {
          states.push(job.state);
          progresses.push(job.progressDone);
        },
        onFinished: (job) => {
          finished.push(job);
        },
      });
      controller.start(makeJob('PENDING'));
    });

    getJobMock
      .mockResolvedValueOnce(makeJob('RUNNING', { progressDone: 10 }))
      .mockResolvedValueOnce(makeJob('RUNNING', { progressDone: 50 }))
      .mockResolvedValueOnce(makeJob('RUNNING', { progressDone: 80 }))
      .mockResolvedValueOnce(makeJob('SUCCEEDED', { progressDone: 100, result: { clauseCount: 3 } }));

    expect(controller.polling.value).toBe(true);
    expect(getJobMock).not.toHaveBeenCalled();

    // 第 1 次：1000ms 后
    await vi.advanceTimersByTimeAsync(1000);
    expect(getJobMock).toHaveBeenCalledTimes(1);
    expect(controller.job.value?.progressDone).toBe(10);

    // 下一次间隔 1500ms（1000 × 1.5）
    await vi.advanceTimersByTimeAsync(1499);
    expect(getJobMock).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(getJobMock).toHaveBeenCalledTimes(2);

    // 下一次间隔 2250ms（1500 × 1.5）
    await vi.advanceTimersByTimeAsync(2249);
    expect(getJobMock).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(1);
    expect(getJobMock).toHaveBeenCalledTimes(3);

    // 下一次间隔 3375ms（2250 × 1.5）
    await vi.advanceTimersByTimeAsync(3374);
    expect(getJobMock).toHaveBeenCalledTimes(3);
    await vi.advanceTimersByTimeAsync(1);
    expect(getJobMock).toHaveBeenCalledTimes(4);

    expect(controller.polling.value).toBe(false);
    expect(finished).toHaveLength(1);
    expect(finished[0]?.state).toBe('SUCCEEDED');
    expect(finished[0]?.result).toEqual({ clauseCount: 3 });
    expect(states).toEqual(['RUNNING', 'RUNNING', 'RUNNING', 'SUCCEEDED']);
    expect(progresses).toEqual([10, 50, 80, 100]);

    // 终态后不再轮询（即便等很久）
    await vi.advanceTimersByTimeAsync(30000);
    expect(getJobMock).toHaveBeenCalledTimes(4);
    scope.stop();
  });

  it('退避封顶 5s：多次 RUNNING 后间隔不再增长', async () => {
    const scope = effectScope();
    let controller!: JobPollingController;
    scope.run(() => {
      controller = useJobPolling();
      controller.start('9');
    });
    getJobMock.mockResolvedValue(makeJob('RUNNING'));

    // 1s
    await vi.advanceTimersByTimeAsync(1000);
    expect(getJobMock).toHaveBeenCalledTimes(1);
    // +1.5s
    await vi.advanceTimersByTimeAsync(1500);
    expect(getJobMock).toHaveBeenCalledTimes(2);
    // +2.25s
    await vi.advanceTimersByTimeAsync(2250);
    expect(getJobMock).toHaveBeenCalledTimes(3);
    // +3.375s
    await vi.advanceTimersByTimeAsync(3375);
    expect(getJobMock).toHaveBeenCalledTimes(4);
    // +5s（封顶）
    await vi.advanceTimersByTimeAsync(5000);
    expect(getJobMock).toHaveBeenCalledTimes(5);
    // 仍为 5s
    await vi.advanceTimersByTimeAsync(4999);
    expect(getJobMock).toHaveBeenCalledTimes(5);
    await vi.advanceTimersByTimeAsync(1);
    expect(getJobMock).toHaveBeenCalledTimes(6);

    controller.stop();
    await vi.advanceTimersByTimeAsync(10000);
    expect(getJobMock).toHaveBeenCalledTimes(6);
    expect(controller.polling.value).toBe(false);
    scope.stop();
  });

  it('start 传入已终态任务时立即回调且不轮询', () => {
    const scope = effectScope();
    const finished: Job[] = [];
    let controller!: JobPollingController;
    scope.run(() => {
      controller = useJobPolling({ onFinished: (job) => finished.push(job) });
      controller.start(makeJob('FAILED', { errorCode: 'SAE-KB-2004', errorMessage: '解析失败' }));
    });
    expect(finished).toHaveLength(1);
    expect(finished[0]?.state).toBe('FAILED');
    expect(finished[0]?.errorCode).toBe('SAE-KB-2004');
    expect(controller.polling.value).toBe(false);
    vi.advanceTimersByTime(10000);
    expect(getJobMock).not.toHaveBeenCalled();
    scope.stop();
  });

  it('网络抖动时退避重试；404 立即停止', async () => {
    const scope = effectScope();
    let controller!: JobPollingController;
    const errors: unknown[] = [];
    scope.run(() => {
      controller = useJobPolling({ onError: (err) => errors.push(err) });
      controller.start('9');
    });

    getJobMock.mockRejectedValueOnce(new ApiError({ status: 0, code: 'SAE-SYS-5000', title: '网络异常', detail: '超时' }));
    await vi.advanceTimersByTimeAsync(1000);
    expect(errors).toHaveLength(1);
    expect(controller.polling.value).toBe(true);
    expect(getJobMock).toHaveBeenCalledTimes(1);

    // 失败后仍按退避重试（下一次 1500ms）
    getJobMock.mockResolvedValueOnce(makeJob('SUCCEEDED'));
    await vi.advanceTimersByTimeAsync(1500);
    expect(getJobMock).toHaveBeenCalledTimes(2);
    expect(controller.polling.value).toBe(false);

    // 404：停止轮询，不再重试
    controller.start('10');
    getJobMock.mockRejectedValueOnce(new ApiError({ status: 404, code: 'SAE-JOB-2002', title: '任务不存在', detail: '任务不存在' }));
    await vi.advanceTimersByTimeAsync(1000);
    expect(controller.polling.value).toBe(false);
    expect(errors).toHaveLength(2);
    const callsAfter404 = getJobMock.mock.calls.length;
    await vi.advanceTimersByTimeAsync(20000);
    expect(getJobMock.mock.calls.length).toBe(callsAfter404);
    scope.stop();
  });

  it('停止后忽略在途请求的返回结果', async () => {
    const scope = effectScope();
    let controller!: JobPollingController;
    let updates = 0;
    scope.run(() => {
      controller = useJobPolling({ onUpdate: () => (updates += 2) });
      controller.start('9');
    });
    const pending = deferred<Job>();
    getJobMock.mockReturnValueOnce(pending.promise);
    await vi.advanceTimersByTimeAsync(1000);
    controller.stop();
    pending.resolve(makeJob('SUCCEEDED'));
    await Promise.resolve();
    await Promise.resolve();
    expect(updates).toBe(0);
    expect(controller.job.value).toBeNull();
    scope.stop();
  });

  it('作用域销毁时自动停止轮询', async () => {
    const scope = effectScope();
    let controller!: JobPollingController;
    scope.run(() => {
      controller = useJobPolling();
      controller.start('9');
    });
    getJobMock.mockResolvedValue(makeJob('RUNNING'));
    await vi.advanceTimersByTimeAsync(1000);
    expect(getJobMock).toHaveBeenCalledTimes(1);
    scope.stop();
    expect(controller.polling.value).toBe(false);
    await vi.advanceTimersByTimeAsync(10000);
    expect(getJobMock).toHaveBeenCalledTimes(1);
  });
});
