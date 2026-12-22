package com.dwl.registry.grpc;

import io.grpc.Metadata;
import io.grpc.MethodDescriptor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * DWL Registry 真 gRPC HTTP/2 双向流协议描述符（零拷贝 byte[] Marshaller，跨平台零 protoc 依赖）。
 */
public final class RegistryGrpcProtocol {

    public static final String SERVICE_NAME = "dwl.registry.v1.RegistryStreamService";
    public static final String FULL_METHOD_CONNECT = SERVICE_NAME + "/Connect";

    public static final Metadata.Key<String> TOKEN_HEADER =
            Metadata.Key.of("x-registry-token", Metadata.ASCII_STRING_MARSHALLER);

    public static final MethodDescriptor.Marshaller<byte[]> RAW_BYTES_MARSHALLER = new MethodDescriptor.Marshaller<>() {
        @Override
        public InputStream stream(byte[] value) {
            return new ByteArrayInputStream(value == null ? new byte[0] : value);
        }

        @Override
        public byte[] parse(InputStream stream) {
            try {
                return stream.readAllBytes();
            } catch (IOException e) {
                throw new RuntimeException("读取 gRPC 帧失败", e);
            }
        }
    };

    public static final MethodDescriptor<byte[], byte[]> CONNECT_METHOD =
            MethodDescriptor.<byte[], byte[]>newBuilder()
                    .setType(MethodDescriptor.MethodType.BIDI_STREAMING)
                    .setFullMethodName(FULL_METHOD_CONNECT)
                    .setRequestMarshaller(RAW_BYTES_MARSHALLER)
                    .setResponseMarshaller(RAW_BYTES_MARSHALLER)
                    .build();

    private RegistryGrpcProtocol() {}
}
