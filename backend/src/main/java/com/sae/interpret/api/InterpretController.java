package com.sae.interpret.api;

import com.sae.common.api.PageResponse;
import com.sae.interpret.api.dto.InterpretRequest;
import com.sae.interpret.api.dto.InterpretResponse;
import com.sae.interpret.api.dto.NoteCreateRequest;
import com.sae.interpret.api.dto.NoteCreatedDto;
import com.sae.interpret.api.dto.NoteDto;
import com.sae.interpret.app.InterpretAppService;
import com.sae.interpret.app.NoteAppService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F2 条款解读与笔记接口（m4-spec §4/§5）：
 *
 * <ul>
 *   <li>POST /api/ai/clause-interpret（登录即可；URL 前缀按规划放在 /api/ai/ 下，但代码属 interpret 模块）→ 200 InterpretResponse；</li>
 *   <li>POST /api/interpret/notes（登录）→ 201 {noteId, createdAt}；</li>
 *   <li>GET /api/interpret/notes?projectId&amp;clauseId&amp;mine&amp;page&amp;pageSize（登录）→ 200 PageResponse&lt;NoteDto&gt;；</li>
 *   <li>GET /api/interpret/notes/{noteId}（登录）→ 200 NoteDto；不存在 404 SAE-INT-2001。</li>
 * </ul>
 *
 * <p>权限：全部登录即可（未登录 401 SAE-AUTH-3001）。入参校验在应用层完成（SAE-INT-1001 + fieldErrors），
 * 控制器不做业务判断。</p>
 */
@RestController
public class InterpretController {

    private final InterpretAppService interpretAppService;
    private final NoteAppService noteAppService;

    public InterpretController(InterpretAppService interpretAppService, NoteAppService noteAppService) {
        this.interpretAppService = interpretAppService;
        this.noteAppService = noteAppService;
    }

    /** 条款解读（登录即可）：生成结构化解读草稿；AI 失败时仍 200 + aiStatus=NOT_GENERATED + degradeReason。 */
    @PostMapping("/api/ai/clause-interpret")
    public InterpretResponse interpret(@RequestBody(required = false) InterpretRequest request) {
        return interpretAppService.interpret(request);
    }

    /** 保存解读笔记（登录即可）→ 201 {noteId, createdAt(+08:00)}。 */
    @PostMapping("/api/interpret/notes")
    public ResponseEntity<NoteCreatedDto> createNote(@RequestBody(required = false) NoteCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(noteAppService.create(request));
    }

    /** 笔记列表（登录即可）：projectId/clauseId 可选过滤；mine=true 只看自己。 */
    @GetMapping("/api/interpret/notes")
    public PageResponse<NoteDto> listNotes(@RequestParam(required = false) String projectId,
                                           @RequestParam(required = false) String clauseId,
                                           @RequestParam(required = false) Boolean mine,
                                           @RequestParam(required = false) Integer page,
                                           @RequestParam(required = false) Integer pageSize) {
        return noteAppService.list(projectId, clauseId, mine, page, pageSize);
    }

    /** 笔记详情（登录即可）；不存在 → 404 SAE-INT-2001。 */
    @GetMapping("/api/interpret/notes/{noteId}")
    public NoteDto getNote(@PathVariable String noteId) {
        return noteAppService.get(noteId);
    }
}
