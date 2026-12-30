package com.sae.file.infra;

import com.sae.file.domain.FileStorage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 本地目录文件存储（{@code sae.file.storage-root}）。
 *
 * <p>安全约束：存储键只允许 64 位小写 hex（sha256），解析后的路径必须仍位于根目录之下（防路径穿越）。
 * 写入采用「先写临时文件再原子替换」，避免半截文件被读到；同一内容（同 sha256）且大小一致时跳过写。</p>
 */
@Component
public class LocalFileStorage implements FileStorage {

    private static final Pattern STORAGE_KEY_PATTERN = Pattern.compile("[0-9a-f]{64}");

    private final Path root;

    public LocalFileStorage(FileProperties properties) {
        this.root = Paths.get(properties.storageRoot()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.root);
        } catch (IOException ex) {
            throw new UncheckedIOException("无法创建文件存储目录：" + this.root, ex);
        }
    }

    @Override
    public void put(String storageKey, byte[] content) {
        if (content == null) {
            throw new IllegalArgumentException("文件内容不能为空");
        }
        Path target = resolve(storageKey);
        try {
            if (Files.isRegularFile(target) && Files.size(target) == content.length) {
                return;
            }
            Path temp = Files.createTempFile(root, "upload-", ".tmp");
            try {
                Files.write(temp, content);
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("写入文件内容失败", ex);
        }
    }

    @Override
    public byte[] read(String storageKey) {
        Path target = resolve(storageKey);
        if (!Files.isRegularFile(target)) {
            throw new IllegalStateException("文件内容不存在：" + storageKey);
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException ex) {
            throw new UncheckedIOException("读取文件内容失败", ex);
        }
    }

    @Override
    public boolean exists(String storageKey) {
        return Files.isRegularFile(resolve(storageKey));
    }

    @Override
    public long usableSpaceBytes() {
        try {
            return fileStore().getUsableSpace();
        } catch (IOException ex) {
            throw new UncheckedIOException("读取存储分区可用空间失败", ex);
        }
    }

    @Override
    public long totalSpaceBytes() {
        try {
            return fileStore().getTotalSpace();
        } catch (IOException ex) {
            throw new UncheckedIOException("读取存储分区总空间失败", ex);
        }
    }

    private FileStore fileStore() {
        try {
            return Files.getFileStore(root);
        } catch (IOException ex) {
            throw new UncheckedIOException("读取存储分区空间信息失败", ex);
        }
    }

    private Path resolve(String storageKey) {
        if (storageKey == null || !STORAGE_KEY_PATTERN.matcher(storageKey).matches()) {
            throw new IllegalArgumentException("非法的存储键（只允许 64 位小写 sha256 hex）");
        }
        Path target = root.resolve(storageKey).normalize();
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("非法的存储键（路径越界）");
        }
        return target;
    }
}
