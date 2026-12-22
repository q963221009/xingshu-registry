package com.dwl.registry.client.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DwlRegistryModels {

    public static final String SERVICE_NAME = "dwl.registry.v1.RegistryStreamService";
    public static final Metadata.Key<String> TOKEN_HEADER =
            Metadata.Key.of("x-registry-token", Metadata.ASCII_STRING_MARSHALLER);

    public static final MethodDescriptor.Marshaller<byte[]> RAW_BYTES = new MethodDescriptor.Marshaller<>() {
        @Override
        public InputStream stream(byte[] value) {
            return new ByteArrayInputStream(value == null ? new byte[0] : value);
        }

        @Override
        public byte[] parse(InputStream stream) {
            try {
                return stream.readAllBytes();
            } catch (IOException e) {
                throw new RuntimeException("解析 gRPC 帧失败", e);
            }
        }
    };

    public static final MethodDescriptor<byte[], byte[]> CONNECT_METHOD =
            MethodDescriptor.<byte[], byte[]>newBuilder()
                    .setType(MethodDescriptor.MethodType.BIDI_STREAMING)
                    .setFullMethodName(SERVICE_NAME + "/Connect")
                    .setRequestMarshaller(RAW_BYTES)
                    .setResponseMarshaller(RAW_BYTES)
                    .build();

    private DwlRegistryModels() {}

    @Data
    @Builder
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ClientInstance {
        @JsonCreator
        public ClientInstance() {
            this.weight = 1.0d;
            this.healthy = true;
            this.enabled = true;
            this.ephemeral = true;
            this.clusterName = "DEFAULT";
            this.metadata = new LinkedHashMap<>();
        }
        private String namespaceId;
        private String groupName;
        private String serviceName;
        private String instanceId;
        private String ip;
        private int port;
        @Builder.Default
        private double weight = 1.0d;
        @Builder.Default
        private boolean healthy = true;
        @Builder.Default
        private boolean enabled = true;
        @Builder.Default
        private boolean ephemeral = true;
        @Builder.Default
        private String clusterName = "DEFAULT";
        @Builder.Default
        private Map<String, String> metadata = new LinkedHashMap<>();
    }

    @Data
    @Builder
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ClientSnapshot {
        @JsonCreator public ClientSnapshot() {}
        private String namespaceId;
        private String groupName;
        private String serviceName;
        private long revision;
        private long updatedAtMs;
        private int totalCount;
        private int healthyCount;
        private boolean protectTriggered;
        private List<ClientInstance> instances;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ClientFrame {
        @JsonCreator public ClientFrame() {}
        private String type;
        private String requestId;
        private String namespaceId;
        private String groupName;
        private String serviceName;
        private List<String> serviceNames;
        private String dataId;
        private List<String> dataIds;
        private String md5;
        private Long revision;
        private String message;
        private ClientInstance instance;
        private ClientSnapshot snapshot;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ConfigPayload {
        @JsonCreator public ConfigPayload() {}
        private String namespaceId;
        private String groupName;
        private String dataId;
        private String content;
        private String contentType;
        private String md5;
        private long revision;
        private boolean hasGray;
        private boolean grayHit;
        private String grayName;
    }
}
