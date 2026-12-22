package com.dwl.registry.client.core;

import com.dwl.registry.client.model.DwlRegistryModels;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 本地磁盘快照容灾缓存（服务端全不可达或冷启动断网时仍可兜底恢复服务拓扑与配置）。
 */
public class LocalDiskSnapshotCache {

    private static final Logger log = LoggerFactory.getLogger(LocalDiskSnapshotCache.class);

    private final Path baseDir;
    private final ObjectMapper mapper;

    public LocalDiskSnapshotCache(String cacheDir, ObjectMapper mapper) {
        this.baseDir = Path.of(cacheDir == null || cacheDir.isBlank()
                ? System.getProperty("user.home") + "/.dwl-registry-cache"
                : cacheDir);
        this.mapper = mapper;
    }

    public void saveServiceSnapshot(String ns, String group, String service, DwlRegistryModels.ClientSnapshot snap) {
        if (snap == null) return;
        writeAtomic(serviceFile(ns, group, service), snap);
    }

    public DwlRegistryModels.ClientSnapshot loadServiceSnapshot(String ns, String group, String service) {
        return readFile(serviceFile(ns, group, service), DwlRegistryModels.ClientSnapshot.class);
    }

    public void saveConfig(DwlRegistryModels.ConfigPayload cfg) {
        if (cfg == null) return;
        writeAtomic(configFile(cfg.getNamespaceId(), cfg.getGroupName(), cfg.getDataId()), cfg);
    }

    public DwlRegistryModels.ConfigPayload loadConfig(String ns, String group, String dataId) {
        return readFile(configFile(ns, group, dataId), DwlRegistryModels.ConfigPayload.class);
    }

    private Path serviceFile(String ns, String group, String service) {
        return baseDir.resolve("services").resolve(safe(ns) + "__" + safe(group) + "__" + safe(service) + ".json");
    }

    private Path configFile(String ns, String group, String dataId) {
        return baseDir.resolve("configs").resolve(safe(ns) + "__" + safe(group) + "__" + safe(dataId) + ".json");
    }

    private void writeAtomic(Path target, Object value) {
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            String json = mapper.writeValueAsString(value);
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            try {
                Files.createDirectories(target.getParent());
                Files.writeString(target, mapper.writeValueAsString(value), StandardCharsets.UTF_8);
            } catch (Exception ignored) {
                log.debug("[DWL-REG-SDK] 写入本地容灾快照失败 file={}: {}", target, e.getMessage());
            }
        }
    }

    private <T> T readFile(Path file, Class<T> type) {
        try {
            if (!Files.isRegularFile(file)) return null;
            return mapper.readValue(Files.readString(file, StandardCharsets.UTF_8), type);
        } catch (Exception e) {
            return null;
        }
    }

    private static String safe(String s) {
        if (s == null || s.isBlank()) return "default";
        return s.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
