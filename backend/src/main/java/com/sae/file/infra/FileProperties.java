package com.sae.file.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文件模块配置（application.yml 的 {@code sae.file.*}）。
 *
 * @param storageRoot   本地存储根目录（web 根之外；启动时自动创建）
 * @param maxUploadMb   单文件大小上限（MB）
 * @param maxPdfPages   PDF 页数上限
 * @param maxXlsxRows   Excel 导入数据行上限（供 rule 模块读取同一配置口径）
 * @param diskWatermark 磁盘水位：已用超过该比例（usable/total < 1 - watermark）时拒绝上传
 */
@ConfigurationProperties(prefix = "sae.file")
public record FileProperties(
        String storageRoot,
        int maxUploadMb,
        int maxPdfPages,
        int maxXlsxRows,
        double diskWatermark) {
}
