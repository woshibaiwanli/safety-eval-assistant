package com.sae.file.infra;

import com.sae.file.api.FileKind;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** file_object 表的数据访问（只追加 + 按 id 查未删除行；物理内容按 storage_key 落盘）。 */
@Repository
public class FileObjectRepository {

    /** 一行文件元数据（kind 直接映射为 API 枚举；pageCount 可空表示未解析或解析失败）。 */
    public record FileRow(
            long id,
            String originalName,
            String extension,
            String contentType,
            long sizeBytes,
            String sha256,
            FileKind kind,
            String storageKey,
            Integer pageCount,
            long uploadedBy,
            OffsetDateTime createdAt) {
    }

    private static final String COLUMNS = "id, original_name, extension, content_type, size_bytes, sha256, kind,"
            + " storage_key, page_count, uploaded_by, created_at";

    private static final RowMapper<FileRow> ROW_MAPPER = (rs, rowNum) -> {
        int pageCount = rs.getInt("page_count");
        Integer pageCountValue = rs.wasNull() ? null : pageCount;
        return new FileRow(
                rs.getLong("id"),
                rs.getString("original_name"),
                rs.getString("extension"),
                rs.getString("content_type"),
                rs.getLong("size_bytes"),
                rs.getString("sha256"),
                FileKind.valueOf(rs.getString("kind")),
                rs.getString("storage_key"),
                pageCountValue,
                rs.getLong("uploaded_by"),
                rs.getObject("created_at", OffsetDateTime.class));
    };

    private final JdbcClient jdbc;

    public FileObjectRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public FileRow insert(String originalName, String extension, String contentType, long sizeBytes, String sha256,
                          FileKind kind, String storageKey, Integer pageCount, long uploadedBy) {
        return jdbc.sql("""
                        INSERT INTO file_object
                            (original_name, extension, content_type, size_bytes, sha256, kind, storage_key,
                             page_count, uploaded_by)
                        VALUES (:originalName, :extension, :contentType, :sizeBytes, :sha256, :kind, :storageKey,
                                :pageCount, :uploadedBy)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("originalName", originalName)
                .param("extension", extension)
                .param("contentType", contentType)
                .param("sizeBytes", sizeBytes)
                .param("sha256", sha256)
                .param("kind", kind.name())
                .param("storageKey", storageKey)
                .param("pageCount", pageCount, Types.INTEGER)
                .param("uploadedBy", uploadedBy)
                .query(ROW_MAPPER)
                .single();
    }

    public Optional<FileRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM file_object WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }
}
