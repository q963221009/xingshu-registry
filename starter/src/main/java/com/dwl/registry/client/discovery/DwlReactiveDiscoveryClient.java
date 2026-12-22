package com.dwl.registry.client.discovery;

import com.dwl.registry.client.core.DwlRegistryGrpcClient;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import reactor.core.publisher.Flux;

public class DwlReactiveDiscoveryClient implements ReactiveDiscoveryClient {

    private final DwlRegistryGrpcClient client;

    public DwlReactiveDiscoveryClient(DwlRegistryGrpcClient client) {
        this.client = client;
    }

    @Override
    public String description() {
        return "DWL Standalone gRPC ReactiveDiscoveryClient";
    }

    @Override
    public Flux<ServiceInstance> getInstances(String serviceId) {
        return Flux.fromIterable(client.getInstances(serviceId))
                .map(DwlDiscoveryClient::toServiceInstance);
    }

    @Override
    public Flux<String> getServices() {
        return Flux.fromIterable(client.getServiceNames());
    }
}
