package com.sae.interpret.app;

import com.sae.interpret.api.InterpretPort;
import com.sae.interpret.api.dto.InterpretRequest;
import com.sae.interpret.api.dto.InterpretResponse;
import org.springframework.stereotype.Service;

/** InterpretPort 实现：直接委托给已有的 InterpretAppService.interpret。 */
@Service
public class InterpretPortImpl implements InterpretPort {

    private final InterpretAppService interpretAppService;

    public InterpretPortImpl(InterpretAppService interpretAppService) {
        this.interpretAppService = interpretAppService;
    }

    @Override
    public InterpretResponse interpret(InterpretRequest request) {
        return interpretAppService.interpret(request);
    }
}
