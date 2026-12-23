package com.dwl.registry.client.configdata;

import com.dwl.registry.client.config.DwlRegistryClientProperties;
import org.springframework.boot.context.config.ConfigDataLocation;
import org.springframework.boot.context.config.ConfigDataLocationResolver;
import org.springframework.boot.context.config.ConfigDataLocationResolverContext;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;

import java.util.Collections;
import java.util.List;

public class DwlRegistryConfigDataLocationResolver implements ConfigDataLocationResolver<DwlRegistryConfigDataResource> {

    private static final String PREFIX = "dwl-registry:";

    @Override
    public boolean isResolvable(ConfigDataLocationResolverContext context, ConfigDataLocation location) {
        return location.hasPrefix(PREFIX);
    }

    @Override
    public List<DwlRegistryConfigDataResource> resolve(ConfigDataLocationResolverContext context, ConfigDataLocation location) {
        String raw = location.getNonPrefixedValue(PREFIX).trim();
        if (raw.isEmpty()) {
            return Collections.emptyList();
        }
        Binder binder = context.getBinder();
        DwlRegistryClientProperties props = binder.bind("dwl.registry", Bindable.of(DwlRegistryClientProperties.class))
                .orElseGet(DwlRegistryClientProperties::new);
        if (!props.isEnabled()) {
            return Collections.emptyList();
        }

        String httpAddr = envFallback(props.getServerHttpAddr(), "DWL_REGISTRY_HTTP_ADDR", "http://dwl-registry:9008");
        String token = envFallback(props.getToken(), "DWL_REGISTRY_TOKEN", "");
        String ns = envFallback(props.getNamespaceId(), "DWL_REGISTRY_NAMESPACE", "public");
        String grp = envFallback(props.getGroupName(), "DWL_REGISTRY_GROUP", "DEFAULT_GROUP");
        String lane = envFallback(props.getLane(), "DWL_REGISTRY_LANE", "");
        String serviceName = props.getServiceName();
        if (serviceName == null || serviceName.isBlank()) {
            serviceName = binder.bind("spring.application.name", String.class).orElse("");
        }

        String dataId = raw;
        int q = raw.indexOf('?');
        if (q > 0) {
            dataId = raw.substring(0, q).trim();
            for (String pair : raw.substring(q + 1).split("&")) {
                String[] kv = pair.split("=", 2);
                if (kv.length == 2) {
                    if ("namespace".equals(kv[0]) || "namespaceId".equals(kv[0])) ns = kv[1].trim();
                    if ("group".equals(kv[0]) || "groupName".equals(kv[0])) grp = kv[1].trim();
                }
            }
        }
        return List.of(new DwlRegistryConfigDataResource(
                httpAddr,
                token,
                ns,
                grp,
                dataId,
                props.getCacheDir(),
                location.isOptional(),
                lane,
                serviceName
        ));
    }

    private static String envFallback(String configured, String envName, String defaultVal) {
        String env = System.getenv(envName);
        if (configured != null && !configured.isBlank() && !configured.equals(defaultVal)) {
            return configured.trim();
        }
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        return (configured == null || configured.isBlank()) ? defaultVal : configured.trim();
    }
}
