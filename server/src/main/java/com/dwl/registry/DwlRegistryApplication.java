package com.dwl.registry;

import com.dwl.registry.config.RegistryProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * DWL 自主可控万级高并发注册与配置中心（端口 9008）。
 *
 * <p>核心架构：
 * <ul>
 *   <li>纯 Spring Boot 4.1.3 WebFlux + Netty 单端口非阻塞架构（HTTP REST + WebSocket 双向长连接）；</li>
 *   <li>服务注册表采用节点内存实时视图 + 零拷贝预序列化快照缓存 + 180ms 窗口合并广播 + 推空保护阈值；</li>
 *   <li>多副本通过 Redis 分片 Hash + Redis Stream 增量同步（无状态水平扩展）；</li>
 *   <li>配置中心基于 PostgreSQL 强一致持久化 + Caffeine L1 缓存 + 敏感字段加密/脱敏 + 完整历史版本回滚。</li>
 * </ul>
 */
@SpringBootApplication(scanBasePackages = {"com.dwl.registry"})
@EnableScheduling
@EnableConfigurationProperties(RegistryProperties.class)
public class DwlRegistryApplication {

    public static void main(String[] args) {
        SpringApplication.run(DwlRegistryApplication.class, args);
    }
}
