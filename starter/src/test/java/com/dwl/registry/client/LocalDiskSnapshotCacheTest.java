package com.dwl.registry.client;

import com.dwl.registry.client.core.LocalDiskSnapshotCache;
import com.dwl.registry.client.model.DwlRegistryModels.ClientInstance;
import com.dwl.registry.client.model.DwlRegistryModels.ClientSnapshot;
import com.dwl.registry.client.model.DwlRegistryModels.ConfigPayload;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocalDiskSnapshotCacheTest {

    @Test
    void savesAndRestoresServiceAndConfigSnapshots(@TempDir Path tempDir) {
        ObjectMapper mapper = new ObjectMapper();
        LocalDiskSnapshotCache cache = new LocalDiskSnapshotCache(tempDir.toString(), mapper);

        ClientSnapshot snap = ClientSnapshot.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-system")
                .revision(7L).totalCount(1).healthyCount(1)
                .instances(List.of(ClientInstance.builder()
                        .serviceName("dwl-system").instanceId("10.0.0.2#9001#DEFAULT")
                        .ip("10.0.0.2").port(9001).weight(1.5d).build()))
                .build();
        cache.saveServiceSnapshot("prod", "DEFAULT_GROUP", "dwl-system", snap);

        ClientSnapshot loaded = cache.loadServiceSnapshot("prod", "DEFAULT_GROUP", "dwl-system");
        assertNotNull(loaded);
        assertEquals(7L, loaded.getRevision());
        assertEquals(1, loaded.getInstances().size());
        assertEquals("10.0.0.2", loaded.getInstances().get(0).getIp());

        ConfigPayload cfg = ConfigPayload.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").dataId("common.yml")
                .content("dwl:\n  mode: standalone\n").contentType("yaml").md5("abc123").revision(3L).build();
        cache.saveConfig(cfg);

        ConfigPayload loadedCfg = cache.loadConfig("prod", "DEFAULT_GROUP", "common.yml");
        assertNotNull(loadedCfg);
        assertEquals("abc123", loadedCfg.getMd5());
        assertTrue(loadedCfg.getContent().contains("standalone"));
    }
}
