package com.dwl.registry.client.config;

import com.dwl.registry.client.configdata.DwlRegistryConfigRefresher;
import com.dwl.registry.client.core.DwlOpenFeatureClient;
import com.dwl.registry.client.core.DwlRegistryGrpcClient;
import com.dwl.registry.client.core.DwlTraceEdgeReporter;
import com.dwl.registry.client.core.DwlTrafficGovernanceEngine;
import com.dwl.registry.client.core.DwlTrafficRouter;
import com.dwl.registry.client.discovery.DwlDiscoveryClient;
import com.dwl.registry.client.discovery.DwlReactiveDiscoveryClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration
@EnableConfigurationProperties(DwlRegistryClientProperties.class)
@ConditionalOnProperty(prefix = "dwl.registry", name = "enabled", havingValue = "true")
public class DwlRegistryAutoConfiguration {

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnMissingBean
    public DwlRegistryGrpcClient dwlRegistryGrpcClient(DwlRegistryClientProperties props,
                                                       Environment env,
                                                       org.springframework.beans.factory.ObjectProvider<ObjectMapper> mapperProvider) {
        if (props.getServiceName() == null || props.getServiceName().isBlank()) {
            props.setServiceName(env.getProperty("spring.application.name", ""));
        }
        if (props.getInstancePort() <= 0) {
            props.setInstancePort(env.getProperty("server.port", Integer.class, 8080));
        }
        return new DwlRegistryGrpcClient(props, mapperProvider.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    @ConditionalOnMissingBean(DwlDiscoveryClient.class)
    public DiscoveryClient dwlDiscoveryClient(DwlRegistryGrpcClient client) {
        return new DwlDiscoveryClient(client);
    }

    @Bean
    @ConditionalOnClass(Flux.class)
    @ConditionalOnMissingBean(DwlReactiveDiscoveryClient.class)
    public ReactiveDiscoveryClient dwlReactiveDiscoveryClient(DwlRegistryGrpcClient client) {
        return new DwlReactiveDiscoveryClient(client);
    }

    @Bean
    @ConditionalOnMissingBean
    public DwlRegistryConfigRefresher dwlRegistryConfigRefresher(ConfigurableEnvironment environment,
                                                                 ApplicationEventPublisher publisher,
                                                                 DwlRegistryGrpcClient client,
                                                                 DwlRegistryClientProperties props) {
        return new DwlRegistryConfigRefresher(environment, publisher, client, props);
    }

    @Bean
    @ConditionalOnMissingBean
    public DwlTrafficRouter dwlTrafficRouter(DwlRegistryGrpcClient client) {
        return new DwlTrafficRouter(client);
    }

    @Bean
    @ConditionalOnMissingBean
    public DwlOpenFeatureClient dwlOpenFeatureClient(DwlRegistryGrpcClient client) {
        return new DwlOpenFeatureClient(client);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnMissingBean
    public DwlTraceEdgeReporter dwlTraceEdgeReporter(DwlRegistryGrpcClient client, DwlRegistryClientProperties props) {
        return new DwlTraceEdgeReporter(client, props);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnMissingBean
    public DwlTrafficGovernanceEngine dwlTrafficGovernanceEngine(DwlRegistryGrpcClient client,
                                                                 DwlRegistryClientProperties props,
                                                                 org.springframework.beans.factory.ObjectProvider<ObjectMapper> mapperProvider) {
        return new DwlTrafficGovernanceEngine(client, props, mapperProvider.getIfAvailable(ObjectMapper::new));
    }
}
