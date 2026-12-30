package com.sae.rule.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.file.api.FileKind;
import com.sae.file.api.FileMeta;
import com.sae.file.api.FileService;
import com.sae.rule.api.dto.ImportResultDto;
import com.sae.rule.api.dto.ImportResultDto.ImportedRule;
import com.sae.rule.api.dto.ImportResultDto.RowResult;
import com.sae.rule.api.dto.ImportResultDto.Summary;
import com.sae.rule.domain.Rule;
import com.sae.rule.domain.RuleFieldDiff;
import com.sae.rule.domain.RuleFieldDiff.Change;
import com.sae.rule.domain.RuleImportRowParser;
import com.sae.rule.domain.RuleImportRowParser.ParsedRow;
import com.sae.rule.domain.RuleImportRowParser.RowError;
import com.sae.rule.domain.RuleInput;
import com.sae.rule.domain.RuleState;
import com.sae.rule.infra.RuleImportTemplate;
import com.sae.rule.infra.RuleRepository;
import com.sae.rule.infra.RuleXlsxReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 规则 Excel 导入（预览 / 提交）。
 *
 * <p>流程：fileId → {@link FileService#require}（不存在 404 SAE-FILE-2001；非 RULE_IMPORT 或非 xlsx → 400 SAE-RULE-1002）
 * → 读字节 → POI 读第一个工作表 → 表头映射（缺必需列 → 400 SAE-RULE-1002）→ 逐行解析校验 → 与库中最新版本比对：</p>
 * <ul>
 *   <li>该 ruleCode 无未删行 → CREATE（新建 DRAFT v1）</li>
 *   <li>最新行为 DRAFT 且 17 个业务字段完全相同 → UNCHANGED；不同 → UPDATE_DRAFT（更新该草稿，version+1）</li>
 *   <li>最新行非 DRAFT 且字段完全相同 → UNCHANGED；不同 → NEW_VERSION（基于最新版本号+1 新建 DRAFT，不改已发布行）</li>
 *   <li>文件内重复 ruleCode：后出现行报错；有错误行时 rows 中该行 action=ERROR，errors 汇总所有错误</li>
 * </ul>
 *
 * <p>commit=false 仅预览；commit=true 时若存在任何错误 → 400 SAE-RULE-1002（整批不导入，field 形如 "3:unitPoints"）；
 * 否则在事务内按“当前库状态”重新判定并应用（幂等，重复导入全部 UNCHANGED 不写入），写审计 RULE_IMPORTED。</p>
 */
@Service
public class RuleImportService {

    private final FileService fileService;
    private final RuleRepository rules;
    private final AuditRecorder audit;

    public RuleImportService(FileService fileService, RuleRepository rules, AuditRecorder audit) {
        this.fileService = fileService;
        this.rules = rules;
        this.audit = audit;
    }

    /** 导入模板 xlsx 字节（POI 内存生成，见 infra.RuleImportTemplate）。 */
    public byte[] templateBytes() {
        return RuleImportTemplate.build();
    }

    /** 仅预览（不落库）。 */
    @Transactional(readOnly = true)
    public ImportResultDto preview(long fileId, CurrentUser actor) {
        return analyze(fileId, false, actor);
    }

    /** 导入入口：commit=false 等同预览；commit=true 校验通过后整批应用。 */
    @Transactional
    public ImportResultDto importFile(long fileId, boolean commit, CurrentUser actor) {
        return analyze(fileId, commit, actor);
    }

    private ImportResultDto analyze(long fileId, boolean commit, CurrentUser actor) {
        FileMeta meta = fileService.require(fileId);
        if (meta.kind() != FileKind.RULE_IMPORT || !"xlsx".equalsIgnoreCase(meta.extension())) {
            throw new ApiException(ErrorCode.RULE_1002,
                    "规则导入只接受 .xlsx 文件（请先通过 POST /api/files?kind=RULE_IMPORT 上传）");
        }
        byte[] bytes = fileService.readBytes(fileId);
        RuleXlsxReader.RawSheet sheet = RuleXlsxReader.read(bytes);
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(sheet.headers());
        if (!mapping.missingRequired().isEmpty()) {
            List<FieldErrorItem> fieldErrors = mapping.missingRequired().stream()
                    .map(column -> new FieldErrorItem(column, null, "缺少必需列"))
                    .toList();
            throw new ApiException(ErrorCode.RULE_1002,
                    "缺少必需列：" + String.join("、", mapping.missingRequired()), fieldErrors);
        }

        List<RowError> errors = new ArrayList<>();
        List<AnalyzedRow> analyzed = new ArrayList<>();
        Set<String> seenCodes = new HashSet<>();
        int totalRows = 0;
        int create = 0;
        int updateDraft = 0;
        int newVersion = 0;
        int unchanged = 0;

        for (RuleXlsxReader.RawRow rawRow : sheet.rows()) {
            totalRows++;
            ParsedRow parsed = RuleImportRowParser.parseRow(rawRow.rowNo(), rawRow.cells(), mapping);
            String code = parsed.ruleCode() == null ? "" : parsed.ruleCode();
            List<RowError> rowErrors = new ArrayList<>(parsed.errors());
            if (!code.isEmpty() && !seenCodes.add(code)) {
                rowErrors.add(new RowError(rawRow.rowNo(), RuleImportRowParser.columnOf("ruleCode"), "ruleCode",
                        "规则编码在文件中重复"));
            }
            if (!rowErrors.isEmpty()) {
                errors.addAll(rowErrors);
                RowResult rowResult = new RowResult(rawRow.rowNo(), code, "ERROR", null, null, List.of(),
                        rowErrors.stream().map(RowError::message).toList());
                analyzed.add(new AnalyzedRow(rowResult, null));
                continue;
            }

            RuleInput input = parsed.input();
            Optional<Rule> latestOpt = rules.findLatestByCode(code);
            RowResult rowResult;
            if (latestOpt.isEmpty()) {
                create++;
                rowResult = new RowResult(rawRow.rowNo(), code, "CREATE", null, 1,
                        RuleFieldDiff.createChanges(input), List.of());
            } else {
                Rule latest = latestOpt.get();
                List<Change> changes = RuleFieldDiff.diff(RuleInput.from(latest), input);
                if (changes.isEmpty()) {
                    unchanged++;
                    rowResult = new RowResult(rawRow.rowNo(), code, "UNCHANGED", null, latest.ruleVersion(),
                            List.of(), List.of());
                } else if (latest.state() == RuleState.DRAFT) {
                    updateDraft++;
                    rowResult = new RowResult(rawRow.rowNo(), code, "UPDATE_DRAFT", String.valueOf(latest.id()),
                            latest.ruleVersion(), changes, List.of());
                } else {
                    newVersion++;
                    rowResult = new RowResult(rawRow.rowNo(), code, "NEW_VERSION", null, latest.ruleVersion() + 1,
                            changes, List.of());
                }
            }
            analyzed.add(new AnalyzedRow(rowResult, input));
        }

        Summary summary = new Summary(totalRows, create, updateDraft, newVersion, unchanged, errors.size());
        boolean canCommit = errors.isEmpty() && (create + updateDraft + newVersion) > 0;
        List<RowResult> rows = analyzed.stream().map(AnalyzedRow::result).toList();

        if (!commit) {
            return new ImportResultDto(false, canCommit, summary, rows, List.copyOf(errors), List.of());
        }
        if (!errors.isEmpty()) {
            List<FieldErrorItem> fieldErrors = errors.stream()
                    .map(e -> new FieldErrorItem(e.rowNo() + ":" + e.field(), e.column(), e.message()))
                    .toList();
            throw new ApiException(ErrorCode.RULE_1002,
                    "导入文件存在 " + errors.size() + " 处错误，未导入任何规则", fieldErrors);
        }

        long userId = Long.parseLong(actor.userId());
        List<ImportedRule> applied = new ArrayList<>();
        try {
            for (AnalyzedRow row : analyzed) {
                if (row.input() == null) {
                    continue;
                }
                RuleInput input = row.input();
                Optional<Rule> latestOpt = rules.findLatestByCode(input.ruleCode());
                if (latestOpt.isEmpty()) {
                    Rule created = rules.insert(input, 1, userId);
                    applied.add(new ImportedRule(String.valueOf(created.id()), input.ruleCode(),
                            created.ruleVersion(), "CREATE"));
                    continue;
                }
                Rule latest = latestOpt.get();
                if (latest.state() == RuleState.DRAFT) {
                    if (RuleFieldDiff.diff(RuleInput.from(latest), input).isEmpty()) {
                        continue;
                    }
                    rules.updateDraft(latest.id(), latest.version(), input, userId);
                    applied.add(new ImportedRule(String.valueOf(latest.id()), input.ruleCode(),
                            latest.ruleVersion(), "UPDATE_DRAFT"));
                } else {
                    if (RuleFieldDiff.diff(RuleInput.from(latest), input).isEmpty()) {
                        continue;
                    }
                    Rule created = rules.insert(input, latest.ruleVersion() + 1, userId);
                    applied.add(new ImportedRule(String.valueOf(created.id()), input.ruleCode(),
                            created.ruleVersion(), "NEW_VERSION"));
                }
            }
        } catch (DuplicateKeyException ex) {
            throw new ApiException(ErrorCode.RULE_1002, "导入时发生并发冲突，请重新预览后再提交");
        }

        Map<String, Object> summaryMap = new LinkedHashMap<>();
        summaryMap.put("totalRows", totalRows);
        summaryMap.put("create", create);
        summaryMap.put("updateDraft", updateDraft);
        summaryMap.put("newVersion", newVersion);
        summaryMap.put("unchanged", unchanged);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("fileId", String.valueOf(fileId));
        detail.put("fileName", meta.originalName());
        detail.put("summary", summaryMap);
        detail.put("applied", applied.size());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RULE_IMPORTED,
                userId, actor.username(), "RULE_IMPORT", String.valueOf(fileId),
                "导入规则文件 " + meta.originalName() + "：新增 " + create + "、更新草稿 " + updateDraft
                        + "、新版本 " + newVersion + "、无变化 " + unchanged, detail));

        return new ImportResultDto(true, canCommit, summary, rows, List.of(), List.copyOf(applied));
    }

    /** 分析中间结果：行结果 + 对应入参（ERROR 行为 null）。 */
    private record AnalyzedRow(RowResult result, RuleInput input) {
    }
}
