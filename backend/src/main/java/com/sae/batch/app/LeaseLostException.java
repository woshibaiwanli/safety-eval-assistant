package com.sae.batch.app;

/**
 * 任务租约已失效（心跳/进度更新被 fencing 拒绝）：说明本 worker 的 attempt 已被回收器判定过期。
 * worker 捕获后直接放弃、不再写任何终态，由回收器 / 下一次 attempt 接管。
 */
class LeaseLostException extends RuntimeException {

    LeaseLostException(String message) {
        super(message);
    }
}
