package com.sae.kb.api.dto;

/** 停用/替代执行结果：最新版本 DTO + 受影响统计（M2 恒 0）。 */
public record DeactivateResultDto(VersionDto version, int affectedIssues, int affectedInLedger) {
}
