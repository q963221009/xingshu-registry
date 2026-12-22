package com.dwl.registry.client.configdata;

import com.dwl.registry.client.core.DwlRegistryHttpClient;
import com.dwl.registry.client.core.LocalDiskSnapshotCache;
import com.dwl.registry.client.model.DwlRegistryModels.ConfigPayload;
import org.springframework.boot.context.config.ConfigData;
import org.springframework.boot.context.config.ConfigDataLoader;
import org.springframework.boot.context.config.ConfigDataLoaderContext;
import org.springframework.boot.context.config.ConfigDataResourceNotFoundException;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class DwlRegistryConfigDataLoader implements ConfigDataLoader<DwlRegistryConfigDataResource> {

    private final YamlPropertySourceLoader yamlLoader = new YamlPropertySourceLoader();
    private final PropertiesPropertySourceLoader propsLoader = new PropertiesPropertySourceLoader();

    @Override
    public ConfigData load(ConfigDataLoaderContext context, DwlRegistryConfigDataResource res) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        DwlRegistryHttpClient http = new DwlRegistryHttpClient(res.getServerHttpAddr(), res.getToken(), mapper);
        LocalDiskSnapshotCache disk = new LocalDiskSnapshotCache(res.getCacheDir(), mapper);

        ConfigPayload payload = http.fetchConfig(res.getNamespaceId(), res.getGroupName(), res.getDataId());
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

        byte[] raw = (payload.getContent() == null ? "" : payload.getContent()).getBytes(StandardCharsets.UTF_8);
        String sourceName = "dwl-registry:" + res.getNamespaceId() + "/" + res.getGroupName() + "/" + res.getDataId();
        ByteArrayResource byteRes = new ByteArrayResource(raw, sourceName);

        String type = payload.getContentType() == null ? "" : payload.getContentType().toLowerCase();
        boolean isProps = "properties".equals(type) || res.getDataId().toLowerCase().endsWith(".properties");
        List<PropertySource<?>> sources = isProps
                ? propsLoader.load(sourceName, byteRes)
                : yamlLoader.load(sourceName, byteRes);
        return new ConfigData(sources);
    }
}
