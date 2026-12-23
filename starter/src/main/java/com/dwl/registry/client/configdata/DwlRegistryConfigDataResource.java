package com.dwl.registry.client.configdata;

import org.springframework.boot.context.config.ConfigDataResource;

import java.util.Objects;

public class DwlRegistryConfigDataResource extends ConfigDataResource {

    private final String serverHttpAddr;
    private final String token;
    private final String namespaceId;
    private final String groupName;
    private final String dataId;
    private final String cacheDir;
    private final boolean optionalResource;
    private final String lane;
    private final String serviceName;

    public DwlRegistryConfigDataResource(String serverHttpAddr, String token, String namespaceId,
                                         String groupName, String dataId, String cacheDir, boolean optional) {
        this(serverHttpAddr, token, namespaceId, groupName, dataId, cacheDir, optional, "", "");
    }

    public DwlRegistryConfigDataResource(String serverHttpAddr, String token, String namespaceId,
                                         String groupName, String dataId, String cacheDir, boolean optional,
                                         String lane, String serviceName) {
        super(optional);
        this.serverHttpAddr = serverHttpAddr;
        this.token = token;
        this.namespaceId = namespaceId;
        this.groupName = groupName;
        this.dataId = dataId;
        this.cacheDir = cacheDir;
        this.optionalResource = optional;
        this.lane = lane == null ? "" : lane.trim();
        this.serviceName = serviceName == null ? "" : serviceName.trim();
    }

    public String getServerHttpAddr() { return serverHttpAddr; }
    public String getToken() { return token; }
    public String getNamespaceId() { return namespaceId; }
    public String getGroupName() { return groupName; }
    public String getDataId() { return dataId; }
    public String getCacheDir() { return cacheDir; }
    public boolean isOptionalResource() { return optionalResource; }
    public String getLane() { return lane; }
    public String getServiceName() { return serviceName; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DwlRegistryConfigDataResource that)) return false;
        return Objects.equals(namespaceId, that.namespaceId)
                && Objects.equals(groupName, that.groupName)
                && Objects.equals(dataId, that.dataId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(namespaceId, groupName, dataId);
    }

    @Override
    public String toString() {
        return "dwl-registry:" + namespaceId + "/" + groupName + "/" + dataId;
    }
}
