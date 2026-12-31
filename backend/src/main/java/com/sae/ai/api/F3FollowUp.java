package com.sae.ai.api;

/**
 * F3 追问项（输入缺失或只有模糊表述时生成，供前端渲染追问表单）。
 *
 * @param field     对应槽位键（time/location/object/quantity/personnel/defect/risk）
 * @param label     中文标签
 * @param why       为什么要追问（中文说明）
 * @param inputType DATE|TEXT|NUMBER|SELECT
 * @param required  是否关键事实（缺失将阻断提交复核）
 * @param options   SELECT 时的逗号分隔选项（可空）
 */
public record F3FollowUp(String field, String label, String why, String inputType,
                         boolean required, String options) {
}
