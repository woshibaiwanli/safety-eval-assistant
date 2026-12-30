package com.sae.rule.domain;

import java.math.BigDecimal;

/**
 * 阶梯分档的一档：次数区间 [from, to] 对应分值 points；to 为 null 表示无上限（仅最后一档允许）。
 *
 * <p>JSON 形态：{@code {"from":1,"to":2,"points":2}}、{@code {"from":3,"to":null,"points":4}}。</p>
 */
public record StepTier(Integer from, Integer to, BigDecimal points) {
}
