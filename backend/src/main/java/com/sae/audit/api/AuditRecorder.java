package com.sae.audit.api;

/** 审计写入端口（其它模块通过它留痕；具体落库在 audit.app / audit.infra）。 */
public interface AuditRecorder {

    void record(AuditRecord record);
}
