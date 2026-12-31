package com.sae.retrieval.app;

import com.sae.retrieval.api.RetrievalPort;
import com.sae.retrieval.api.dto.SearchResponse;
import java.util.Map;
import org.springframework.stereotype.Service;

/** RetrievalPort 实现：直接委托给已有的 RetrievalAppService.search（零逻辑复制）。 */
@Service
public class RetrievalPortImpl implements RetrievalPort {

    private final RetrievalAppService retrievalAppService;

    public RetrievalPortImpl(RetrievalAppService retrievalAppService) {
        this.retrievalAppService = retrievalAppService;
    }

    @Override
    public SearchResponse search(Map<String, Object> body) {
        return retrievalAppService.search(body);
    }
}
