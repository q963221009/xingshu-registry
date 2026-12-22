package com.dwl.registry.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * WebSocket 双向长连接协议帧（数据面全双工通信，零 protoc 构建依赖）。
 */
@Data
@Builder
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class WsFrame {

    @JsonCreator
    public WsFrame() {
    }

    /**
     * 请求类型（Client -> Server）：
     * - REGISTER       注册实例（并绑定当前 WS 会话，断连毫秒摘流）
     * - DEREGISTER     主动下线实例
     * - HEARTBEAT      轻量心跳续约
     * - SUBSCRIBE      按需订阅服务列表（serviceNames）
     * - UNSUBSCRIBE    取消订阅服务
     * - CONFIG_WATCH   按需监听配置键（dataIds）
     *
     * 推送类型（Server -> Client）：
     * - ACK            操作确认
     * - PUSH_SERVICE   合并窗口后的服务快照增量推送（零拷贝复用预序列化帧）
     * - PUSH_CONFIG    100B 轻量配置变更信号（dataId + md5 + revision）
     * - ERROR          错误提示
     */
    private String type;
    private String requestId;
    private String namespaceId;
    private String groupName;
    private String serviceName;
    private List<String> serviceNames;
    private List<String> dataIds;
    private RegistryInstance instance;
    private ServiceSnapshot snapshot;
    private String dataId;
    private String md5;
    private Long revision;
    private String message;
    private Map<String, Object> extra;
}
