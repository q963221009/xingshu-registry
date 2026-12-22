package com.dwl.registry.client.discovery;

import com.dwl.registry.client.core.DwlRegistryGrpcClient;
import com.dwl.registry.client.model.DwlRegistryModels.ClientInstance;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class DwlDiscoveryClient implements DiscoveryClient {

    private final DwlRegistryGrpcClient client;

    public DwlDiscoveryClient(DwlRegistryGrpcClient client) {
        this.client = client;
    }

    @Override
    public String description() {
        return "DWL Standalone gRPC DiscoveryClient";
    }

    @Override
    public List<ServiceInstance> getInstances(String serviceId) {
        List<ClientInstance> raw = client.getInstances(serviceId);
        List<ServiceInstance> out = new ArrayList<>(raw.size());
        for (ClientInstance inst : raw) {
            out.add(toServiceInstance(inst));
        }
        return out;
    }

    @Override
    public List<String> getServices() {
        return client.getServiceNames();
    }

    static ServiceInstance toServiceInstance(ClientInstance inst) {
        Map<String, String> meta = new LinkedHashMap<>();
        if (inst.getMetadata() != null) {
            meta.putAll(inst.getMetadata());
        }
        meta.put("dwl.weight", String.valueOf(inst.getWeight()));
        meta.put("dwl.cluster", inst.getClusterName() == null ? "DEFAULT" : inst.getClusterName());
        boolean secure = "true".equalsIgnoreCase(meta.get("secure"));
        return new DefaultServiceInstance(
                inst.getInstanceId(),
                inst.getServiceName(),
                inst.getIp(),
                inst.getPort(),
                secure,
                meta
        );
    }
}
