package com.dwl.registry.core;

import com.dwl.registry.config.RegistryProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 滚动发布变更窗口合并器（默认 180ms）：
 * <p>万级集群滚动升级时，1 秒内可能有数十个 Pod 连续上下线；
 * 本组件将同一 serviceKey 在一个窗口内的多次变更合并为 1 次版本广播，抑制 O(N^2) 推送风暴。</p>
 */
@Component
public class PushCoalescer {

    private static final Logger log = LoggerFactory.getLogger(PushCoalescer.class);

    private final RegistryProperties properties;
    private final RegistryMetrics metrics;
    private final Set<String> pendingKeys = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService scheduler;
    private volatile Consumer<String> flushHandler;

    public PushCoalescer(RegistryProperties properties, RegistryMetrics metrics) {
        this.properties = properties;
        this.metrics = metrics;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "dwl-reg-push-coalescer");
            t.setDaemon(true);
            return t;
        });
    }

    public void setFlushHandler(Consumer<String> handler) {
        this.flushHandler = handler;
    }

    /**
     * 提交一个服务变更事件：若该 serviceKey 已在待推送窗口内，直接合并返回（零额外调度开销）。
     */
    public void scheduleServicePush(String serviceKey) {
        if (serviceKey == null || serviceKey.isBlank()) {
            return;
        }
        metrics.incPushRequested();
        if (!pendingKeys.add(serviceKey)) {
            return;
        }
        long delayMs = Math.max(0L, properties.getPushCoalesceMs());
        if (delayMs == 0L) {
            flushOne(serviceKey);
            return;
        }
        scheduler.schedule(() -> flushOne(serviceKey), delayMs, TimeUnit.MILLISECONDS);
    }

    /**
     * 立即刷出指定服务（用于单测断言或手动强推）。
     */
    public void flushNow(String serviceKey) {
        if (pendingKeys.remove(serviceKey)) {
            emit(serviceKey);
        }
    }

    private void flushOne(String serviceKey) {
        if (!pendingKeys.remove(serviceKey)) {
            return;
        }
        emit(serviceKey);
    }

    private void emit(String serviceKey) {
        metrics.incPushCoalesced();
        Consumer<String> handler = this.flushHandler;
        if (handler != null) {
            try {
                handler.accept(serviceKey);
            } catch (Exception e) {
                log.warn("[DWL-REG] 合并推送回调异常 serviceKey={}: {}", serviceKey, e.getMessage());
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }
}
