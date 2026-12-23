package com.dwl.registry.client.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 星枢（XingShu）服务注册与配置中心客户端属性配置。
 * <p>配合 {@code spring-boot-configuration-processor} 自动生成 IDE 元数据提示。</p>
 */
@Data
@ConfigurationProperties(prefix = "dwl.registry")
public class DwlRegistryClientProperties {
    /** 是否启用星枢客户端 SDK；默认关闭，接入或灰度切换时显式设置为 {@code true}。 */
    private boolean enabled = false;
    /** 服务端 HTTP 数据面地址，支持单节点（{@code http://127.0.0.1:9008}）或多节点逗号分隔列表。 */
    private String serverHttpAddr = "http://dwl-registry:9008";
    /** 可选的多节点 gRPC 地址列表（逗号分隔，如 {@code host1:9009,host2:9009}）；为空时回退 {@code grpcHost:grpcPort}。 */
    private String grpcAddrs = "";
    /** 单节点或兜底 gRPC 服务端主机名/IP。 */
    private String grpcHost = "dwl-registry";
    /** gRPC HTTP/2 双向长连接端口，默认 {@code 9009}。 */
    private int grpcPort = 9009;
    /** 是否自动从服务端 {@code GET /v1/data/cluster/nodes} 动态发现集群在线节点列表（默认开启）。 */
    private boolean autoDiscoverNodes = true;
    /** 数据面访问令牌（对应服务端 {@code DWL_REGISTRY_CLIENT_TOKEN}，支持环境变量 {@code DWL_REGISTRY_TOKEN} 注入）。 */
    private String token = "";
    /** 命名空间标识（如 {@code prod} / {@code dev} / {@code public}），用于环境与业务域隔离。 */
    private String namespaceId = "public";
    /** 服务与配置分组名称，默认 {@code DEFAULT_GROUP}。 */
    private String groupName = "DEFAULT_GROUP";
    /** 注册到星枢的服务名称；留空时自动取 {@code spring.application.name}。 */
    private String serviceName = "";
    /** 实例对外注册 IP；留空时优先取 {@code POD_IP} 环境变量，再回退本机地址。 */
    private String instanceIp = "";
    /** 实例对外服务端口；小于等于 0 时自动取 {@code server.port}（默认 8080）。 */
    private int instancePort = 0;
    /** 实例负载均衡权重，默认 {@code 1.0}。 */
    private double weight = 1.0d;
    /** 实例逻辑集群名，默认 {@code DEFAULT}。 */
    private String clusterName = "DEFAULT";
    /** 灰度泳道标签（如 {@code canary} / {@code blue} / {@code green}），自动写入实例元数据并参与灰度配置与泳道路由。 */
    private String lane = "";
    /** 声明当前微服务依赖的上游服务列表（逗号分隔，如 {@code dwl-system,dwl-auth}），用于拓扑构建与爆炸半径推演。 */
    private String dependsOn = "";
    /** 是否启用真实调用链边采集与批量上报，默认开启。 */
    private boolean traceTelemetryEnabled = true;
    /** 调用链边批量上报周期（毫秒），默认 {@code 15000}。 */
    private long traceFlushIntervalMs = 15_000L;
    /** 是否启用流量/泳道路由策略拉取与本地决策，默认开启。 */
    private boolean trafficPolicyEnabled = true;
    /** 流量策略本地缓存刷新周期（毫秒），默认 {@code 15000}。 */
    private long policyRefreshIntervalMs = 15_000L;
    /** 是否自动向星枢注册当前服务实例，默认开启（仅消费配置/发现的客户端可设为 {@code false}）。 */
    private boolean registerEnabled = true;
    /** gRPC 心跳保活发送间隔（毫秒），默认 {@code 10000}（最小 3000）。 */
    private long heartbeatIntervalMs = 10_000L;
    /** 配置 MD5 定时对账间隔（毫秒），默认 {@code 60000}（最小 15000）。 */
    private long reconcileIntervalMs = 60_000L;
    /** 本地磁盘快照容灾缓存目录，默认 {@code ${user.home}/.dwl-registry-cache}。 */
    private String cacheDir = System.getProperty("user.home") + "/.dwl-registry-cache";
    /** 附加到当前实例的自定义元数据键值对。 */
    private Map<String, String> metadata = new LinkedHashMap<>();
}
