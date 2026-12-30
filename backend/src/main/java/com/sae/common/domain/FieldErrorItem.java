package com.sae.common.domain;

/** 字段级校验错误（对应 Problem Details 的 fieldErrors[]）。rejectedValue 可为 null（缺字段场景）。 */
public record FieldErrorItem(String field, Object rejectedValue, String reason) {

    public static FieldErrorItem of(String field, String reason) {
        return new FieldErrorItem(field, null, reason);
    }
}
