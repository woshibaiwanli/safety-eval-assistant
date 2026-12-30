package com.sae.file.domain;

/**
 * 文件二进制存储端口（纯 Java，不依赖 Spring/JDBC）。
 *
 * <p>存储键即内容的 sha256（64 位小写 hex），同一内容只落一份物理文件；具体实现（本地目录）在 infra 层。</p>
 */
public interface FileStorage {

    /** 写入：幂等——目标已存在且大小一致则跳过写；否则先写临时文件再原子替换。 */
    void put(String storageKey, byte[] content);

    /** 读取：不存在抛 {@link IllegalStateException}（由上层翻译成 404 SAE-FILE-2001）。 */
    byte[] read(String storageKey);

    boolean exists(String storageKey);

    /** 存储目录所在分区的可用字节数（磁盘水位校验用）。 */
    long usableSpaceBytes();

    /** 存储目录所在分区的总字节数。 */
    long totalSpaceBytes();
}
