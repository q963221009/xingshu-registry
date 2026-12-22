package com.dwl.registry.client.configdata;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import com.dwl.registry.client.core.DwlRegistryGrpcClient;
import com.dwl.registry.client.model.DwlRegistryModels.ConfigPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 星枢 v2.0 Spring Boot 真·配置热刷新引擎：
 * <ul>
 *   <li>自动识别启动期经 {@code spring.config.import: dwl-registry:...} 加载的全部配置源并注册 gRPC 实时监听；</li>
 *   <li>配置变更推送抵达时，热替换 {@link ConfigurableEnvironment} 中对应的 {@link PropertySource}，
 *       精准计算 {@code changedKeys} 并发布 Spring Cloud {@link EnvironmentChangeEvent}（原生驱动 {@code @RefreshScope} 与 {@code @ConfigurationProperties} 重载）；</li>
 *   <li>自动扫描并触发所有标注了 {@link RegistryConfigListener} 的业务回调方法。</li>
 * </ul>
 */
public class DwlRegistryConfigRefresher implements SmartLifecycle, BeanPostProcessor {

    private static final Logger log = LoggerFactory.getLogger(DwlRegistryConfigRefresher.class);
    private static final String SOURCE_PREFIX = "dwl-registry:";

    private final ConfigurableEnvironment environment;
    private final ApplicationEventPublisher eventPublisher;
    private final DwlRegistryGrpcClient grpcClient;
    private final DwlRegistryClientProperties props;

    private final YamlPropertySourceLoader yamlLoader = new YamlPropertySourceLoader();
    private final PropertiesPropertySourceLoader propsLoader = new PropertiesPropertySourceLoader();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final List<ListenerBinding> listenerBindings = new CopyOnWriteArrayList<>();

    private record ListenerBinding(String group, String dataId, Object bean, Method method) {}

    public DwlRegistryConfigRefresher(ConfigurableEnvironment environment,
                                      ApplicationEventPublisher eventPublisher,
                                      DwlRegistryGrpcClient grpcClient,
                                      DwlRegistryClientProperties props) {
        this.environment = environment;
        this.eventPublisher = eventPublisher;
        this.grpcClient = grpcClient;
        this.props = props;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        ReflectionUtils.doWithMethods(bean.getClass(), method -> {
            RegistryConfigListener ann = method.getAnnotation(RegistryConfigListener.class);
            if (ann != null && !ann.dataId().isBlank()) {
                method.setAccessible(true);
                String grp = ann.group().isBlank() ? props.getGroupName() : ann.group().trim();
                ListenerBinding binding = new ListenerBinding(grp, ann.dataId().trim(), bean, method);
                listenerBindings.add(binding);
                if (running.get()) {
                    subscribeListenerBinding(binding);
                }
            }
        });
        return bean;
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) return;
        // 1. 为所有已导入的 dwl-registry PropertySource 自动注册热刷新监听
        Set<String> watchedCoords = new LinkedHashSet<>();
        for (PropertySource<?> ps : environment.getPropertySources()) {
            String name = ps.getName();
            if (name == null || !name.startsWith(SOURCE_PREFIX)) continue;
            String coord = extractCoordinate(name);
            if (coord != null && watchedCoords.add(coord)) {
                String[] parts = coord.split("/", 3);
                if (parts.length == 3) {
                    String grp = parts[1];
                    String did = parts[2];
                    String sourcePrefix = SOURCE_PREFIX + parts[0] + "/" + grp + "/" + did;
                    grpcClient.watchConfig(grp, did, payload -> applyHotRefresh(sourcePrefix, payload));
                    log.info("[DWL-REG-SDK][HOT-REFRESH] 已自动订阅热更新配置: {}/{}/{}", parts[0], grp, did);
                }
            }
        }
        // 2. 绑定全部 @RegistryConfigListener 声明式监听
        for (ListenerBinding b : listenerBindings) {
            subscribeListenerBinding(b);
        }
    }

    /**
     * 核心热替换逻辑：解析新配置 -> 替换 Environment 中的 PropertySource -> 计算变更键 -> 发布 EnvironmentChangeEvent。
     */
    public Set<String> applyHotRefresh(String sourcePrefix, ConfigPayload payload) {
        if (payload == null || payload.getContent() == null) {
            return Set.of();
        }
        try {
            MutablePropertySources sources = environment.getPropertySources();
            Map<String, Object> before = snapshotMatchingProperties(sources, sourcePrefix);

            byte[] raw = payload.getContent().getBytes(StandardCharsets.UTF_8);
            ByteArrayResource res = new ByteArrayResource(raw, sourcePrefix);
            String type = payload.getContentType() == null ? "" : payload.getContentType().toLowerCase();
            boolean isProps = "properties".equals(type) || (payload.getDataId() != null && payload.getDataId().toLowerCase().endsWith(".properties"));
            List<PropertySource<?>> loaded = isProps
                    ? propsLoader.load(sourcePrefix, res)
                    : yamlLoader.load(sourcePrefix, res);

            // 找到原有位置并热替换（兼容 Spring Boot 为多文档 YAML 自动追加的 " (document #0)" 后缀）
            String anchorName = null;
            List<String> oldNames = new java.util.ArrayList<>();
            for (PropertySource<?> ps : sources) {
                if (matchesSourcePrefix(ps.getName(), sourcePrefix)) {
                    if (anchorName == null) anchorName = ps.getName();
                    oldNames.add(ps.getName());
                }
            }

            if (!loaded.isEmpty()) {
                PropertySource<?> firstNew = loaded.get(0);
                if (anchorName != null && sources.contains(anchorName)) {
                    if (anchorName.equals(firstNew.getName())) {
                        sources.replace(anchorName, firstNew);
                    } else {
                        sources.addBefore(anchorName, firstNew);
                    }
                    String prev = firstNew.getName();
                    for (int i = 1; i < loaded.size(); i++) {
                        PropertySource<?> nextPs = loaded.get(i);
                        if (sources.contains(nextPs.getName())) {
                            sources.replace(nextPs.getName(), nextPs);
                        } else {
                            sources.addAfter(prev, nextPs);
                        }
                        prev = nextPs.getName();
                    }
                    for (String old : oldNames) {
                        if (!isNameInList(old, loaded)) {
                            sources.remove(old);
                        }
                    }
                } else {
                    for (int i = loaded.size() - 1; i >= 0; i--) {
                        sources.addFirst(loaded.get(i));
                    }
                }
            }

            Map<String, Object> after = snapshotMatchingProperties(sources, sourcePrefix);
            Set<String> changedKeys = diffKeys(before, after);
            if (!changedKeys.isEmpty() && eventPublisher != null) {
                eventPublisher.publishEvent(new EnvironmentChangeEvent(changedKeys));
                log.info("[DWL-REG-SDK][HOT-REFRESH] 配置 {} 已热更新生效，变更键数={}, revision={}",
                        payload.getDataId(), changedKeys.size(), payload.getRevision());
            }
            return changedKeys;
        } catch (Exception e) {
            log.warn("[DWL-REG-SDK][HOT-REFRESH] 解析或热更新配置失败 dataId={}: {}", payload.getDataId(), e.getMessage());
            return Set.of();
        }
    }

    private void subscribeListenerBinding(ListenerBinding b) {
        grpcClient.watchConfig(b.group(), b.dataId(), payload -> invokeListener(b, payload));
    }

    private void invokeListener(ListenerBinding b, ConfigPayload payload) {
        try {
            Class<?>[] paramTypes = b.method().getParameterTypes();
            if (paramTypes.length == 0) {
                b.method().invoke(b.bean());
            } else if (paramTypes.length == 1 && ConfigPayload.class.isAssignableFrom(paramTypes[0])) {
                b.method().invoke(b.bean(), payload);
            } else if (paramTypes.length == 1 && String.class.equals(paramTypes[0])) {
                b.method().invoke(b.bean(), payload == null ? "" : payload.getContent());
            }
        } catch (Exception e) {
            log.warn("[DWL-REG-SDK][LISTENER] 回调 @RegistryConfigListener 失败 dataId={}: {}", b.dataId(), e.getMessage());
        }
    }

    private static Map<String, Object> snapshotMatchingProperties(MutablePropertySources sources, String prefix) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (PropertySource<?> ps : sources) {
            if (!matchesSourcePrefix(ps.getName(), prefix)) continue;
            if (ps instanceof EnumerablePropertySource<?> eps) {
                for (String key : eps.getPropertyNames()) {
                    out.put(key, eps.getProperty(key));
                }
            }
        }
        return out;
    }

    private static Set<String> diffKeys(Map<String, Object> before, Map<String, Object> after) {
        Set<String> changed = new LinkedHashSet<>();
        for (var e : after.entrySet()) {
            if (!before.containsKey(e.getKey()) || !Objects.equals(before.get(e.getKey()), e.getValue())) {
                changed.add(e.getKey());
            }
        }
        for (String k : before.keySet()) {
            if (!after.containsKey(k)) {
                changed.add(k);
            }
        }
        return changed;
    }

    private static boolean matchesSourcePrefix(String name, String prefix) {
        if (name == null || prefix == null) return false;
        return name.equals(prefix) || name.startsWith(prefix + " ") || name.startsWith("Config resource '" + prefix);
    }

    private static boolean isNameInList(String name, List<PropertySource<?>> list) {
        for (PropertySource<?> ps : list) {
            if (name.equals(ps.getName())) return true;
        }
        return false;
    }

    private static String extractCoordinate(String name) {
        int idx = name.indexOf(SOURCE_PREFIX);
        if (idx < 0) return null;
        String rest = name.substring(idx + SOURCE_PREFIX.length());
        int space = rest.indexOf(' ');
        if (space > 0) rest = rest.substring(0, space);
        if (rest.endsWith("'")) rest = rest.substring(0, rest.length() - 1);
        return rest.trim();
    }

    @Override
    public void stop() {
        running.set(false);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }
}
