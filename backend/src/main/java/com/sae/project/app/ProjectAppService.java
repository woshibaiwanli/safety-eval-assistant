package com.sae.project.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.project.api.dto.CreateProjectRequest;
import com.sae.project.api.dto.ProfileDto;
import com.sae.project.api.dto.ProjectDto;
import com.sae.project.api.dto.SaveProfileRequest;
import com.sae.project.api.dto.UpdateProjectRequest;
import com.sae.project.domain.EnterpriseProfile;
import com.sae.project.domain.ProfileCompleteness;
import com.sae.project.domain.Project;
import com.sae.project.infra.EnterpriseProfileRepository;
import com.sae.project.infra.ProjectRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 项目与企业档案用例（管理员/评估员均可维护，见需求 4.6；不做细粒度项目成员）。
 *
 * <p>写操作全部走 If-Match 乐观锁；版本不匹配返回 409 SAE-PROJ-2002 + currentVersion；
 * 不存在/无权统一 404 SAE-PROJ-2001。审计与业务在同一事务内写入（关键动作失败一起回滚）。</p>
 */
@Service
public class ProjectAppService {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private final ProjectRepository projects;
    private final EnterpriseProfileRepository profiles;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUserProvider;

    public ProjectAppService(ProjectRepository projects, EnterpriseProfileRepository profiles,
                             AuditRecorder audit, CurrentUserProvider currentUserProvider) {
        this.projects = projects;
        this.profiles = profiles;
        this.audit = audit;
        this.currentUserProvider = currentUserProvider;
    }

    @Transactional(readOnly = true)
    public PageResponse<ProjectDto> list(Integer page, Integer pageSize, String keyword, String industry) {
        PageQuery query = PageQuery.of(page, pageSize);
        long total = projects.count(keyword, industry);
        List<ProjectDto> items = total == 0
                ? List.of()
                : projects.search(keyword, industry, query.pageSize(), query.offset()).stream()
                        .map(ProjectAppService::toDto).toList();
        return PageResponse.of(items, query, total);
    }

    @Transactional(readOnly = true)
    public ProjectDto get(long id) {
        return toDto(requireProject(id));
    }

    @Transactional
    public ProjectDto create(CreateProjectRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());

        String name = request.name().trim();
        String code = request.code().trim().toUpperCase(Locale.ROOT);
        String industry = request.industry().trim();
        String scopeNote = request.scopeNote() == null ? "" : request.scopeNote().trim();
        validateDateRange(request.startDate(), request.endDate());

        if (projects.existsByCode(code)) {
            throw duplicateCode(code);
        }
        EnterpriseProfile profile = profiles.insertEmpty(userId);
        Project created;
        try {
            created = projects.insert(name, code, industry, scopeNote, request.startDate(), request.endDate(),
                    profile.id(), userId);
        } catch (DuplicateKeyException ex) {
            throw duplicateCode(code);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", created.code());
        detail.put("name", created.name());
        detail.put("industry", created.industry());
        detail.put("enterpriseProfileId", String.valueOf(created.enterpriseProfileId()));
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.PROJECT_CREATED,
                userId, actor.username(), "PROJECT", String.valueOf(created.id()),
                "新建项目 " + created.name() + "（" + created.code() + "）", detail));
        return toDto(created);
    }

    @Transactional
    public ProjectDto update(long id, int expectedVersion, UpdateProjectRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());

        String name = request.name().trim();
        String industry = request.industry().trim();
        String scopeNote = request.scopeNote() == null ? "" : request.scopeNote().trim();
        validateDateRange(request.startDate(), request.endDate());

        Project current = requireProject(id);
        Optional<Project> updated = projects.update(id, expectedVersion, name, industry, scopeNote,
                request.startDate(), request.endDate(), userId);
        if (updated.isEmpty()) {
            Project latest = projects.findById(id).orElseThrow(() -> notFound(id));
            throw ApiException.conflict(ErrorCode.PROJ_2002, "项目已被他人修改，请刷新后重试", latest.version());
        }

        Map<String, Object> detail = diffProject(current, updated.get());
        if (!detail.isEmpty()) {
            audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.PROJECT_UPDATED,
                    userId, actor.username(), "PROJECT", String.valueOf(id),
                    "修改项目 " + updated.get().name() + "：" + String.join("/", detail.keySet()), detail));
        }
        return toDto(updated.get());
    }

    @Transactional(readOnly = true)
    public ProfileDto getProfile(long projectId) {
        Project project = requireProject(projectId);
        EnterpriseProfile profile = profiles.findById(project.enterpriseProfileId())
                .orElseThrow(() -> notFound(projectId));
        return toProfileDto(projectId, profile);
    }

    @Transactional
    public ProfileDto saveProfile(long projectId, int expectedVersion, SaveProfileRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());

        Project project = requireProject(projectId);
        Optional<EnterpriseProfile> updated = profiles.update(
                project.enterpriseProfileId(), expectedVersion,
                request.companyName().trim(),
                request.industry().trim(),
                cleanList(request.businessTypes()),
                request.scaleNote() == null ? "" : request.scaleNote().trim(),
                cleanList(request.posts()),
                cleanList(request.equipments()),
                cleanList(request.systemElements()),
                request.remark() == null ? "" : request.remark().trim(),
                userId);
        if (updated.isEmpty()) {
            EnterpriseProfile latest = profiles.findById(project.enterpriseProfileId())
                    .orElseThrow(() -> notFound(projectId));
            throw ApiException.conflict(ErrorCode.PROJ_2002, "企业档案已被他人修改，请刷新后重试", latest.version());
        }

        EnterpriseProfile saved = updated.get();
        projects.updateProfileVersion(projectId, saved.version());
        List<String> missing = ProfileCompleteness.missingFields(saved);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("projectId", String.valueOf(projectId));
        detail.put("profileVersion", saved.version());
        detail.put("missingFields", missing);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.PROFILE_UPDATED,
                userId, actor.username(), "ENTERPRISE_PROFILE", String.valueOf(projectId),
                "更新企业档案（版本 " + saved.version() + (missing.isEmpty() ? "，要素齐全" : "，还缺 " + missing.size() + " 项") + "）",
                detail));
        return toProfileDto(projectId, saved);
    }

    private Project requireProject(long id) {
        return projects.findById(id).orElseThrow(() -> notFound(id));
    }

    private static ApiException notFound(long id) {
        return new ApiException(ErrorCode.PROJ_2001, "项目或企业档案不存在或无权访问：" + id);
    }

    private static ApiException duplicateCode(String code) {
        return new ApiException(ErrorCode.PROJ_2003, "项目编号已存在：" + code,
                List.of(new FieldErrorItem("code", code, "DUPLICATE")));
    }

    private static void validateDateRange(LocalDate startDate, LocalDate endDate) {
        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            throw new ApiException(ErrorCode.PROJ_1001, "结束日期不能早于开始日期",
                    List.of(new FieldErrorItem("endDate", endDate.toString(), "结束日期不能早于开始日期")));
        }
    }

    private static List<String> cleanList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                cleaned.add(value.trim());
            }
        }
        return List.copyOf(cleaned);
    }

    private static Map<String, Object> diffProject(Project before, Project after) {
        Map<String, Object> diff = new LinkedHashMap<>();
        addIfChanged(diff, "name", before.name(), after.name());
        addIfChanged(diff, "industry", before.industry(), after.industry());
        addIfChanged(diff, "scopeNote", before.scopeNote(), after.scopeNote());
        addIfChanged(diff, "startDate", before.startDate(), after.startDate());
        addIfChanged(diff, "endDate", before.endDate(), after.endDate());
        return diff;
    }

    private static void addIfChanged(Map<String, Object> diff, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("before", before);
            change.put("after", after);
            diff.put(field, change);
        }
    }

    private static ProjectDto toDto(Project p) {
        return new ProjectDto(
                String.valueOf(p.id()),
                p.name(),
                p.code(),
                p.industry(),
                p.scopeNote(),
                p.startDate(),
                p.endDate(),
                String.valueOf(p.enterpriseProfileId()),
                p.enterpriseProfileVersion(),
                p.version(),
                displayTime(p.createdAt()),
                displayTime(p.updatedAt()));
    }

    private static ProfileDto toProfileDto(long projectId, EnterpriseProfile p) {
        return new ProfileDto(
                String.valueOf(p.id()),
                String.valueOf(projectId),
                p.companyName(),
                p.industry(),
                p.businessTypes(),
                p.scaleNote(),
                p.posts(),
                p.equipments(),
                p.systemElements(),
                p.remark(),
                ProfileCompleteness.missingFields(p),
                p.version(),
                displayTime(p.updatedAt()));
    }

    private static OffsetDateTime displayTime(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
