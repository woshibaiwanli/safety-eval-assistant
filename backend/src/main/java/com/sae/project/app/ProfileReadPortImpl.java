package com.sae.project.app;

import com.sae.project.api.ProfileReadPort;
import com.sae.project.infra.EnterpriseProfileRepository;
import com.sae.project.infra.ProjectRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 企业档案只读端口实现：按项目 id 读 project + enterprise_profile 并组装 {@link ProfileSnapshot}（只读，不校验归属）。
 */
@Service
public class ProfileReadPortImpl implements ProfileReadPort {

    private final ProjectRepository projects;
    private final EnterpriseProfileRepository profiles;

    public ProfileReadPortImpl(ProjectRepository projects, EnterpriseProfileRepository profiles) {
        this.projects = projects;
        this.profiles = profiles;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ProfileSnapshot> findByProjectId(long projectId) {
        return projects.findById(projectId).flatMap(project -> profiles.findById(project.enterpriseProfileId())
                .map(profile -> new ProfileSnapshot(
                        project.id(),
                        profile.id(),
                        profile.version(),
                        profile.companyName(),
                        profile.industry(),
                        profile.businessTypes(),
                        profile.scaleNote(),
                        profile.posts(),
                        profile.equipments(),
                        profile.systemElements(),
                        profile.remark())));
    }
}
