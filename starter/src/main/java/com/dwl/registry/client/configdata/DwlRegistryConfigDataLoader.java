package com.dwl.registry.client.configdata;

import com.dwl.registry.client.core.DwlRegistryHttpClient;
import com.dwl.registry.client.core.LocalDiskSnapshotCache;
import com.dwl.registry.client.model.DwlRegistryModels.ConfigPayload;
import org.springframework.boot.context.config.ConfigData;
import org.springframework.boot.context.config.ConfigDataLoader;
import org.springframework.boot.context.config.ConfigDataLoaderContext;
import org.springframework.boot.context.config.ConfigDataResourceNotFoundException;
import org.springframework.core.env.PropertySource;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;

/**
 * Spring Boot 4 {@link ConfigDataLoader} 实现：在应用启动期拉取星枢远端配置（失败时自动回退本地磁盘快照），
 * 支持 YAML、Properties、JSON、XML（防 XXE）、TOML、INI、HTML 与纯文本共 8 种格式。
 */
public class DwlRegistryConfigDataLoader implements ConfigDataLoader<DwlRegistryConfigDataResource> {

    @Override
    public ConfigData load(ConfigDataLoaderContext context, DwlRegistryConfigDataResource res) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        DwlRegistryHttpClient http = new DwlRegistryHttpClient(res.getServerHttpAddr(), res.getToken(), mapper);
        LocalDiskSnapshotCache disk = new LocalDiskSnapshotCache(res.getCacheDir(), mapper);

        ConfigPayload payload = http.fetchConfig(
                res.getNamespaceId(),
                res.getGroupName(),
                res.getDataId(),
                null,
                res.getLane(),
                res.getServiceName()
        );
        if (payload != null) {
            disk.saveConfig(payload);
        } else {
            payload = disk.loadConfig(res.getNamespaceId(), res.getGroupName(), res.getDataId());
        }
        if (payload == null) {
            if (res.isOptionalResource()) {
                return null;
            }
            throw new ConfigDataResourceNotFoundException(res);
        }

        String sourceName = "dwl-registry:" + res.getNamespaceId() + "/" + res.getGroupName() + "/" + res.getDataId();
        List<PropertySource<?>> sources = DwlConfigPropertySourceParser.parse(
                sourceName,
                res.getDataId(),
                payload.getContentType(),
                payload.getContent()
        );
        return new ConfigData(sources);
    }
}
