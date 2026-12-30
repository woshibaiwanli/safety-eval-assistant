package com.sae.project.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 企业档案保存（全量覆盖 8 个字段）；必须带 If-Match: &lt;profile.version&gt;。 */
public record SaveProfileRequest(
        @NotBlank(message = "企业/场站名称不能为空")
        @Size(max = 128, message = "企业/场站名称不能超过 128 字")
        String companyName,
        @NotBlank(message = "行业不能为空")
        @Size(max = 64, message = "行业不能超过 64 字")
        String industry,
        @NotNull(message = "业态列表不能为空（可为空数组）")
        @Size(max = 50, message = "业态最多 50 项")
        @Valid
        List<@Size(max = 200, message = "每一项不能超过 200 字") String> businessTypes,
        @Size(max = 2000, message = "规模/设备概况不能超过 2000 字")
        String scaleNote,
        @NotNull(message = "岗位清单不能为空（可为空数组）")
        @Size(max = 50, message = "岗位清单最多 50 项")
        @Valid
        List<@Size(max = 200, message = "每一项不能超过 200 字") String> posts,
        @NotNull(message = "设备特征不能为空（可为空数组）")
        @Size(max = 50, message = "设备特征最多 50 项")
        @Valid
        List<@Size(max = 200, message = "每一项不能超过 200 字") String> equipments,
        @NotNull(message = "制度摘要不能为空（可为空数组）")
        @Size(max = 50, message = "制度摘要最多 50 项")
        @Valid
        List<@Size(max = 500, message = "每一项不能超过 500 字") String> systemElements,
        @Size(max = 2000, message = "备注不能超过 2000 字")
        String remark) {
}
