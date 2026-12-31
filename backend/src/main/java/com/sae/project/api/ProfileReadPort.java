package com.sae.project.api;

import java.util.List;
import java.util.Optional;

/**
 * 企业档案只读端口（供 retrieval 等模块按项目取档案快照；不暴露写能力）。
 */
public interface ProfileReadPort {

    /** 按项目 id 取其企业档案快照（只读）；项目不存在返回空。 */
    Optional<ProfileSnapshot> findByProjectId(long projectId);

    /** 档案快照（只读，供 AI 上下文与缓存摘要）。 */
    record ProfileSnapshot(
            long projectId,
            long profileId,
            int profileVersion,
            String companyName,
            String industry,
            List<String> businessTypes,
            String scaleNote,
            List<String> posts,
            List<String> equipments,
            List<String> systemElements,
            String remark) {
    }
}
