package com.dwl.registry.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 配置项、历史版本与命名空间模型。
 */
public final class ConfigEntry {

    private ConfigEntry() {}

    public static String buildConfigKey(String namespaceId, String groupName, String dataId) {
        String ns = (namespaceId == null || namespaceId.isBlank()) ? "public" : namespaceId.trim();
        String grp = (groupName == null || groupName.isBlank()) ? "DEFAULT_GROUP" : groupName.trim();
        String did = dataId == null ? "" : dataId.trim();
        return ns + "@@" + grp + "@@" + did;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private Long id;
        private String namespaceId;
        private String groupName;
        private String dataId;
        private String content;
        private String contentType;
        private String md5;
        private long revision;
        private boolean encrypted;
        private String description;
        private String grayRules;
        private String createBy;
        private LocalDateTime createTime;
        private String updateBy;
        private LocalDateTime updateTime;
        private int watcherCount;
        private boolean hasGray;
        private boolean grayHit;
        private String grayName;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class History {
        private Long id;
        private Long configId;
        private String namespaceId;
        private String groupName;
        private String dataId;
        private String content;
        private String contentType;
        private String md5;
        private long revision;
        private boolean encrypted;
        private String opType;
        private String changeSummary;
        private String operator;
        private LocalDateTime createTime;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Namespace {
        private Long id;
        private String namespaceId;
        private String namespaceName;
        private String description;
        private int status;
        private long configCount;
        private long serviceCount;
    }
}
