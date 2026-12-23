package com.dwl.registry.client.config;

import com.dwl.registry.client.feign.DwlRegistryFeignInterceptor;
import feign.RequestInterceptor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = DwlRegistryAutoConfiguration.class)
@ConditionalOnClass(RequestInterceptor.class)
@ConditionalOnProperty(prefix = "dwl.registry", name = "enabled", havingValue = "true")
public class DwlRegistryFeignAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public DwlRegistryFeignInterceptor dwlRegistryFeignInterceptor(DwlRegistryClientProperties props) {
        return new DwlRegistryFeignInterceptor(props);
    }
}
