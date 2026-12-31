package com.sae.file.api;

import com.sae.auth.api.CurrentUser;

/**
 * 文件服务端口（file 模块对其它模块与 API 层暴露的唯一入口）。
 *
 * <p>权限口径：上传仅 ADMIN（控制器 @PreAuthorize）；读取/下载：ADMIN 可访问任意文件，ASSESSOR 仅能访问自己上传的文件，
 * 越权与不存在统一 404 SAE-FILE-2001。跨模块（kb/rule）读文件走 {@link #require}/{@link #readBytes}，不做用户归属校验
 * （调用方已在自身用例里完成 ADMIN 鉴权）。</p>
 */
public interface FileService {

    /**
     * 上传并落盘：扩展名/魔数/大小/PDF 页数/磁盘水位校验；sha256 落盘（同内容复用同一物理文件）；写 file_object 与审计。
     * 支持 kind = STANDARD_DOC（pdf/docx，仅 ADMIN）、RULE_IMPORT（xlsx，仅 ADMIN）与 REMEDIATION_BATCH（xlsx/docx，登录用户，M6 批量整改）。
     */
    FileDto upload(byte[] bytes, String originalFilename, String contentType, FileKind kind, CurrentUser actor);

    /** 元数据查询：不存在或无权 → 404 SAE-FILE-2001。 */
    FileDto metadata(long fileId, CurrentUser actor);

    /** 鉴权下载：不存在或无权 → 404 SAE-FILE-2001。 */
    FileContent download(long fileId, CurrentUser actor);

    /** 跨模块取元数据：不存在 → 404 SAE-FILE-2001。 */
    FileMeta require(long fileId);

    /** 跨模块读取文件内容：不存在 → 404 SAE-FILE-2001。 */
    byte[] readBytes(long fileId);
}
