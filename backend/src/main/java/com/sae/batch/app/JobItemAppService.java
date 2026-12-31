package com.sae.batch.app;

import com.sae.batch.api.JobItemService;
import com.sae.batch.api.JobItemView;
import com.sae.batch.infra.JobItemRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 任务行服务实现：薄封装 {@link JobItemRepository}（单条 SQL 自动提交/短事务）。
 * 权限不在本层做——调用方先通过 {@code JobService.get(jobId, actor)} 校验任务可见性。
 */
@Service
public class JobItemAppService implements JobItemService {

    private final JobItemRepository items;

    public JobItemAppService(JobItemRepository items) {
        this.items = items;
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobItemView> list(long jobId) {
        return items.listByJob(jobId);
    }

    @Override
    @Transactional(readOnly = true)
    public JobItemView get(long jobId, long itemId) {
        return items.findById(jobId, itemId).orElse(null);
    }

    @Override
    @Transactional
    public JobItemView ensureRow(long jobId, int seqNo, Integer rowNo, String refType, String refId,
                                 String payloadJson) {
        return items.findByRowNo(jobId, rowNo)
                .orElseGet(() -> items.insert(jobId, seqNo, rowNo, refType, refId, payloadJson));
    }

    @Override
    @Transactional
    public void markRunning(long itemId) {
        items.markRunning(itemId);
    }

    @Override
    @Transactional
    public void finish(long itemId, String state, String errorCode, String errorMessage, String resultJson) {
        items.finish(itemId, state, errorCode, errorMessage, resultJson);
    }

    @Override
    @Transactional
    public boolean resetRowToPending(long itemId) {
        return items.resetToPending(itemId);
    }

    @Override
    @Transactional
    public int resetRowsToPending(long jobId, String fromState) {
        return items.resetByState(jobId, fromState);
    }
}
