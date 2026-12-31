package com.sae.interpret.api.dto;

/** 企业档案摘要（仅当请求带 projectId 且档案存在时返回；否则为 null）。 */
public record ProfileDto(String projectId, String profileId, int profileVersion, String companyName,
                         String industry) {
}
