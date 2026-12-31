import { http, request } from './http';
import type { FileMeta } from '@/types/kb';

/** 上传用途：标准原文（pdf/docx）、规则导入表（xlsx）或批量整改导入表（xlsx/docx） */
export type UploadKind = 'STANDARD_DOC' | 'RULE_IMPORT' | 'REMEDIATION_BATCH';

/**
 * 上传文件（multipart，字段名固定为 file）。
 * 不手动设置 Content-Type，交给浏览器/axios 自动带 boundary。
 */
export function uploadFile(file: File, kind: UploadKind): Promise<FileMeta> {
  const form = new FormData();
  form.append('file', file);
  return request<FileMeta>({
    url: '/api/files',
    method: 'POST',
    params: { kind },
    data: form,
  });
}

export function getFile(fileId: string): Promise<FileMeta> {
  return request<FileMeta>({ url: `/api/files/${encodeURIComponent(fileId)}`, method: 'GET' });
}

/** 下载地址（同源 cookie 会话可直接用于 <a href> 或 window.open） */
export function downloadFileUrl(fileId: string): string {
  return `/api/files/${encodeURIComponent(fileId)}/download`;
}

/** 以 blob 方式下载并触发浏览器保存；文件名优先取 Content-Disposition，其次用传入的兜底名 */
export async function downloadFile(fileId: string, fallbackName = 'download'): Promise<void> {
  const response = await http.get<Blob>(`/api/files/${encodeURIComponent(fileId)}/download`, {
    responseType: 'blob',
  });
  const disposition = String(response.headers['content-disposition'] ?? '');
  const fileName = parseContentDispositionFileName(disposition) || fallbackName;
  saveBlob(response.data, fileName);
}

/** 从 Content-Disposition 中解析文件名：优先 RFC 5987 的 filename*，其次普通 filename */
export function parseContentDispositionFileName(disposition: string): string | null {
  if (!disposition) {
    return null;
  }
  const starMatch = /filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)/i.exec(disposition);
  if (starMatch && starMatch[1]) {
    try {
      return decodeURIComponent(starMatch[1].trim().replace(/^"|"$/g, ''));
    } catch {
      // 解码失败时继续尝试普通 filename
    }
  }
  const plainMatch = /filename\s*=\s*"?([^";]+)"?/i.exec(disposition);
  if (plainMatch && plainMatch[1]) {
    return plainMatch[1].trim();
  }
  return null;
}

/** 触发浏览器下载任意 blob（模板下载也走这里） */
export function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = fileName;
  anchor.style.display = 'none';
  document.body.appendChild(anchor);
  anchor.click();
  document.body.removeChild(anchor);
  // 延迟释放，避免部分浏览器下载尚未开始就失效
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
