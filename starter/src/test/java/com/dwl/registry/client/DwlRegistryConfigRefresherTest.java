package com.dwl.registry.client;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import com.dwl.registry.client.configdata.DwlRegistryConfigRefresher;
import com.dwl.registry.client.configdata.RegistryConfigListener;
import com.dwl.registry.client.core.DwlRegistryGrpcClient;
import com.dwl.registry.client.model.DwlRegistryModels.ConfigPayload;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DwlRegistryConfigRefresherTest {

    static class DemoListenerBean {
        final AtomicReference<String> received = new AtomicReference<>();

        @RegistryConfigListener(dataId = "demo-app.yml")
        public void onDemoConfig(String content) {
            received.set(content);
        }
    }

    @Test
    void hotRefreshesEnvironmentAndPublishesEnvironmentChangeEvent() {
        StandardEnvironment env = new StandardEnvironment();
        String sourcePrefix = "dwl-registry:prod/DEFAULT_GROUP/demo-app.yml";
        env.getPropertySources().addFirst(new MapPropertySource(sourcePrefix, Map.of(
                "app.rateLimit", 100,
                "app.mode", "stable"
        )));

        List<Set<String>> publishedEvents = new ArrayList<>();
        DwlRegistryClientProperties props = new DwlRegistryClientProperties();
        props.setNamespaceId("prod");
        DwlRegistryGrpcClient client = new DwlRegistryGrpcClient(props, new ObjectMapper());

        DwlRegistryConfigRefresher refresher = new DwlRegistryConfigRefresher(
                env,
                evt -> {
                    if (evt instanceof EnvironmentChangeEvent ece) {
                        publishedEvents.add(ece.getKeys());
                    }
                },
                client,
                props
        );

        // 注册 @RegistryConfigListener Bean
        DemoListenerBean bean = new DemoListenerBean();
        refresher.postProcessAfterInitialization(bean, "demoListenerBean");

        // 模拟 gRPC 推送新 YAML 配置
        ConfigPayload updated = ConfigPayload.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").dataId("demo-app.yml")
                .contentType("yaml").revision(2L).md5("new-md5")
                .content("app:\n  rateLimit: 500\n  mode: canary\n  featureX: true\n")
                .build();

        Set<String> changed = refresher.applyHotRefresh(sourcePrefix, updated);
        assertTrue(changed.contains("app.rateLimit"));
        assertTrue(changed.contains("app.mode"));
        assertTrue(changed.contains("app.featureX"));
        assertEquals("500", env.getProperty("app.rateLimit"));
        assertEquals("canary", env.getProperty("app.mode"));
        assertEquals("true", env.getProperty("app.featureX"));
        assertEquals(1, publishedEvents.size());
        assertEquals(changed, publishedEvents.get(0));
    }
}
