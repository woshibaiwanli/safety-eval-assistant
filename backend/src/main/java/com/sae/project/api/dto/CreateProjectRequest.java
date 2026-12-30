package com.sae.project.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record CreateProjectRequest(
        @NotBlank(message = "项目名称不能为空")
        @Size(max = 128, message = "项目名称不能超过 128 字")
        String name,
        @NotBlank(message = "项目编号不能为空")
        @Size(max = 64, message = "项目编号不能超过 64 位")
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9-]{1,63}$", message = "项目编号只能包含字母、数字和短横线（2–64 位）")
        String code,
        @NotBlank(message = "行业不能为空")
        @Size(max = 64, message = "行业不能超过 64 字")
        String industry,
        @Size(max = 500, message = "评估范围说明不能超过 500 字")
        String scopeNote,
        LocalDate startDate,
        LocalDate endDate) {
}
