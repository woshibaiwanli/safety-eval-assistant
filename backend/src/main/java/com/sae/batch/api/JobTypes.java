package com.sae.batch.api;

/** 任务类型常量（与 job.job_type CHECK 白名单保持一致）。 */
public final class JobTypes {

    public static final String KB_PARSE = "KB_PARSE";
    public static final String KB_REINDEX = "KB_REINDEX";
    public static final String KB_INDEX = "KB_INDEX";
    public static final String EMBEDDING_BACKFILL = "EMBEDDING_BACKFILL";
    public static final String REMEDIATION_BATCH = "REMEDIATION_BATCH";

    private JobTypes() {
    }
}
