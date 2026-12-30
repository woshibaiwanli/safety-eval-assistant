package com.sae.project.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * 更新项目：PATCH 语义为"覆盖全部可编辑字段"（前端编辑弹窗总是提交这 5 个字段）；
 * 清空起止日期传 null，清空评估范围传空串。必须带 If-Match: &lt;version&gt;。
 */
public record UpdateProjectRequest(
        @NotBlank(message = "项目名称不能为空")
        @Size(max = 128, message = "项目名称不能超过 128 字")
        String name,
        @NotBlank(message = "行业不能为空")
        @Size(max = 64, message = "行业不能超过 64 字")
        String industry,
        @Size(max = 500, message = "评估范围说明不能超过 500 字")
        String scopeNote,
        LocalDate startDate,
        LocalDate endDate) {
}
