package com.sae.kb.app;

import com.sae.auth.api.CurrentUser;
import com.sae.file.api.FileDto;
import com.sae.file.api.FileKind;
import com.sae.file.api.FileService;
import org.springframework.stereotype.Service;

/**
 * 源文件上传编排（本身不加事务）：版本校验 → 落盘入库 → 绑版本，三步分开，避免长期持锁/白白落盘。
 *
 * <p>为什么单独一个 Bean：绑定步骤需要独立事务（{@code StandardAppService.bindUploadedFile} 上的 @Transactional
 * 只有在跨 Bean 调用时才会被 Spring 代理拦截）；同时上传失败（如非 DRAFT 已在落盘前拦截）不产生孤儿文件。
 * 极端情况下绑定失败会留下一个无引用的 file_object 记录（内容按 sha256 落盘，可接受）。</p>
 */
@Service
public class KbUploadService {

    private final StandardAppService standardAppService;
    private final FileService fileService;

    public KbUploadService(StandardAppService standardAppService, FileService fileService) {
        this.standardAppService = standardAppService;
        this.fileService = fileService;
    }

    /**
     * 上传标准源文件并绑定到草稿版本。
     *
     * @return 上传后的文件元数据（FileDto，201/200 返回给前端）
     * @throws com.sae.common.domain.ApiException 版本不存在（KB_2001）、非草稿（KB_2003，落盘前校验）、
     *                                            文件校验失败（FILE_1001/1002/1003，由 FileService 抛出）
     */
    public FileDto uploadSource(long vid, byte[] bytes, String originalFilename, String contentType,
                                CurrentUser actor) {
        // ① 先校验版本存在且为草稿：非 DRAFT → KB_2003（在落盘前拦截）
        standardAppService.assertDraftVersionForUpload(vid);
        // ② 文件校验 + 落盘 + file_object（FileService.upload 自带 REQUIRED 事务）
        FileDto file = fileService.upload(bytes, originalFilename, contentType, FileKind.STANDARD_DOC, actor);
        // ③ 单独事务绑定版本：source_* / parse_state='NOT_PARSED' / 清解析错误 / version+1
        standardAppService.bindUploadedFile(vid, file);
        return file;
    }
}
