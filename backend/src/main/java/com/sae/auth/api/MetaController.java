package com.sae.auth.api;

import com.sae.common.api.PageQuery;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 字典与前端配置。后端是枚举中文文案的唯一来源（前端缓存失败时才回退内置最小镜像）。
 * M1 先下发全量枚举字典（后续里程碑新增枚举只追加条目，不改已有 code）。
 */
@RestController
@RequestMapping("/api/meta")
public class MetaController {

    private final String aiMode;
    private final int maxUploadMb;

    public MetaController(@Value("${sae.ai.mode:STUB}") String aiMode,
                          @Value("${sae.file.max-upload-mb:20}") int maxUploadMb) {
        this.aiMode = aiMode.trim().toUpperCase(Locale.ROOT);
        this.maxUploadMb = maxUploadMb;
    }

    /** {code,label} 列表；code 永远大写，label 为界面文案。 */
    public record DictItem(String code, String label) {
    }

    private static List<DictItem> items(String... codeLabelPairs) {
        if (codeLabelPairs.length % 2 != 0) {
            throw new IllegalArgumentException("code/label 必须成对");
        }
        java.util.ArrayList<DictItem> list = new java.util.ArrayList<>();
        for (int i = 0; i < codeLabelPairs.length; i += 2) {
            list.add(new DictItem(codeLabelPairs[i], codeLabelPairs[i + 1]));
        }
        return List.copyOf(list);
    }

    @GetMapping("/dictionaries")
    public Map<String, List<DictItem>> dictionaries() {
        Map<String, List<DictItem>> result = new LinkedHashMap<>();
        result.put("issueStates", items(
                "DRAFT", "草稿", "PENDING_FACTS", "待补充", "AI_GENERATED", "已生成",
                "PENDING_REVIEW", "待复核", "CONFIRMED", "已确认", "REJECTED", "已驳回", "VOIDED", "已作废"));
        result.put("scoreStates", items(
                "CALCULATED", "已计算", "PENDING_SUPPLEMENT", "待补充数量",
                "PENDING_MANUAL", "待人工核定", "MANUAL_ADJUSTED", "人工调整"));
        result.put("aiStatuses", items(
                "NOT_GENERATED", "未生成", "GENERATED_DRAFT", "已生成草稿", "INSUFFICIENT_EVIDENCE", "依据不足"));
        result.put("levels", items("GENERAL", "一般", "SERIOUS", "较重", "CRITICAL", "严重"));
        result.put("fieldSources", items(
                "USER_INPUT", "用户输入", "FOLLOW_UP", "追问回答", "ENTERPRISE_PROFILE", "企业档案"));
        result.put("purposes", items(
                "F1_MATCH", "条款匹配", "F2_INTERPRET", "条款解读", "F3_EXTRACT", "要素抽取",
                "F3_NORMALIZE", "文本规范化", "F3_FOLLOWUP", "追问润色", "F4_SINGLE", "整改方案", "EMBED", "向量化",
                "EMBED_QUERY", "查询向量化", "EMBED_DOC", "文档向量化"));
        result.put("relevance", items("STRONG", "强相关", "WEAK", "弱相关", "NONE", "不相关"));
        result.put("confidences", items("HIGH", "高", "MEDIUM", "中", "LOW", "低"));
        result.put("feedbackReasons", items(
                "NOT_RELEVANT", "不相关", "CROSS_INDUSTRY", "跨行业", "WRONG_CLAUSE_NO", "条款号错", "QUOTE_MISMATCH", "原文不符"));
        result.put("degradeReasons", items(
                "EMBEDDING_UNAVAILABLE", "向量服务不可用", "AI_TIMEOUT", "模型超时",
                "AI_RATE_LIMITED", "模型限流", "AI_OUTPUT_INVALID", "模型输出不合法",
                "AI_BUDGET_EXCEEDED", "今日模型额度已用完", "AI_NOT_CONFIGURED", "未配置模型（Stub）",
                "INSUFFICIENT_EVIDENCE", "依据不足", "CIRCUIT_OPEN", "模型熔断中"));
        result.put("suggestedActions", items(
                "ADD_KEYWORDS", "补充关键词", "MANUAL_PICK_CLAUSE", "手动选择条款",
                "UPLOAD_STANDARD", "上传标准", "ENABLE_HISTORY", "启用历史案例",
                "MARK_MANUAL_REVIEW", "转人工核定", "RETRY", "重试"));
        result.put("timeLimits", items(
                "7_WORKDAYS", "一般：7 个工作日", "3_WORKDAYS", "较重：3 个工作日", "24_HOURS", "严重：24 小时"));
        // M5：问题单/台账/整改字典（issueStates 已在上方下发；这里补齐 M5 新增枚举）
        result.put("issueTypes", items(
                "COMPLIANCE", "合规符合性", "MANAGEMENT", "安全管理", "SITE", "现场实体"));
        result.put("severities", items(
                "GENERAL", "一般", "IMPORTANT", "较重", "SEVERE", "严重"));
        result.put("pointsStates", items(
                "CALCULATED", "已计算", "PENDING_MANUAL", "待人工核定",
                "PENDING_SUPPLEMENT", "待补充数量", "MANUAL_ADJUSTED", "人工调整"));
        result.put("evidenceStatuses", items(
                "PENDING_EVIDENCE", "证据待补", "COMPLETE", "证据齐全"));
        result.put("slotSources", items(
                "USER_INPUT", "用户填写", "FOLLOW_UP", "追问回答", "ENTERPRISE_PROFILE", "企业档案"));
        result.put("followupInputTypes", items(
                "DATE", "日期选择", "TEXT", "文本输入", "NUMBER", "数字输入", "SELECT", "下拉选择"));
        return result;
    }

    /** 前端运行参数（需登录）：aiMode 不含任何密钥/URL。 */
    @GetMapping("/config")
    public Map<String, Object> config() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("aiMode", aiMode);
        result.put("pageSizeMax", PageQuery.MAX_PAGE_SIZE);
        result.put("maxUploadMb", maxUploadMb);
        return result;
    }
}
