package com.sae.kb.domain;

import java.time.LocalDate;

/** 发布校验涉及的版本元信息（domain 输入记录）。 */
public record VersionMeta(String reviewerName, LocalDate reviewerDate, LocalDate effectiveDate) {
}
