package com.sae.kb.api.dto;

/** 停用/替代预览请求：action ∈ DEPRECATE / SUPERSEDE；SUPERSEDE 时 supersededByVersionId 必填。 */
public record DeactivatePreviewRequest(String action, String supersededByVersionId) {
}
