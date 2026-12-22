package com.dwl.registry.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.util.Collections;
import java.util.List;

/**
 * 不可变服务发现快照（内置预序列化 JSON 缓存，万级订阅零拷贝广播）。
 */
@Data
@Builder
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ServiceSnapshot {

    @JsonCreator
    public ServiceSnapshot() {
    }

    private String namespaceId;
    private String groupName;
    private String serviceName;
    private long revision;
    private long updatedAtMs;
    private int totalCount;
    private int healthyCount;
    private double protectThreshold;
    /** 是否触发了保护阈值（推空保护：健康比例跌破阈值时 Fail-Open 返回全量实例防雪崩） */
    private boolean protectTriggered;
    @Builder.Default
    private List<RegistryInstance> instances = Collections.emptyList();
}
