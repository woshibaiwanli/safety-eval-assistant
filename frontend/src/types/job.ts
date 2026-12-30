/** 后台任务接口类型（GET /api/jobs、GET /api/jobs/{jobId}）。 */

export type JobState = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'PARTIAL' | 'FAILED' | 'CANCELLED';

export interface Job {
  jobId: string;
  type: string;
  state: JobState;
  progressDone: number;
  progressTotal: number;
  attempt: number;
  maxAttempts: number;
  errorCode: string | null;
  errorMessage: string | null;
  cancelRequested: boolean;
  result: Record<string, unknown> | null;
  createdAt: string | null;
  startedAt: string | null;
  finishedAt: string | null;
}
