package com.dwl.registry.client.config;

import com.dwl.registry.client.core.DwlTraceEdgeReporter;
import com.dwl.registry.client.core.DwlTrafficGovernanceEngine;
import com.dwl.registry.client.web.DwlLaneServletFilter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

@AutoConfiguration(after = DwlRegistryAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "dwl.registry", name = "enabled", havingValue = "true")
public class DwlRegistryWebAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "dwlLaneServletFilterRegistration")
    public FilterRegistrationBean<DwlLaneServletFilter> dwlLaneServletFilterRegistration(
            DwlRegistryClientProperties props,
            DwlTrafficGovernanceEngine governanceEngine,
            DwlTraceEdgeReporter traceReporter) {
        FilterRegistrationBean<DwlLaneServletFilter> bean = new FilterRegistrationBean<>();
        bean.setFilter(new DwlLaneServletFilter(props, governanceEngine, traceReporter));
        bean.addUrlPatterns("/*");
        bean.setName("dwlLaneServletFilter");
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return bean;
    }
}
