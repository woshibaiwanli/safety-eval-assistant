package com.sae.common.api;

import com.sae.common.domain.FieldErrorItem;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.validation.BindingResult;

/** 把 Spring 的 BindingResult 转成 Problem Details 的 fieldErrors[]（按字段名排序，结果稳定便于测试）。 */
public final class ValidationErrors {

    private ValidationErrors() {
    }

    public static List<FieldErrorItem> from(BindingResult bindingResult) {
        List<FieldErrorItem> errors = new ArrayList<>();
        bindingResult.getFieldErrors().forEach(fe -> errors.add(
                new FieldErrorItem(fe.getField(), fe.getRejectedValue(), fe.getDefaultMessage())));
        bindingResult.getGlobalErrors().forEach(oe -> errors.add(
                FieldErrorItem.of("_global", oe.getDefaultMessage())));
        errors.sort(Comparator.comparing(FieldErrorItem::field));
        return errors;
    }
}
