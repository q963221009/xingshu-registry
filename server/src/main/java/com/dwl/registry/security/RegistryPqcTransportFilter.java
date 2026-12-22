package com.dwl.registry.security;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.model.RegistryResult;
import org.reactivestreams.Publisher;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 平台同源 NIST 后量子双向报文传输隧道 WebFilter（优先于鉴权拦截器执行）：
 * - GET  /v1/ops/pqc/public-key  下发 ML-KEM-768 + ML-DSA-65 双公钥与背书签名
 * - POST /v1/ops/pqc/session     ML-KEM-768 密钥封装握手并签发 ML-DSA-65 签章会话
 * - 其余 /v1/ops/** 请求：自动解密 pqc-v1 请求体并双向加密 JSON 响应体，覆盖登录口令与全站业务数据
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RegistryPqcTransportFilter implements WebFilter {

    public static final String HEADER_MSG_ENCRYPT = "X-Message-Encrypt";
    public static final String HEADER_PQC_SID = "X-Pqc-Sid";
    public static final String HEADER_PQC_ACCEPT = "X-Pqc-Accept";
    public static final String HEADER_PQC_CIPHER = "X-Pqc-Cipher";
    public static final String HEADER_PQC_VERIFIED = "X-Pqc-Transport-Verified";
    public static final String HEADER_PQC_POLICY = "X-Pqc-Policy";
    public static final String HEADER_PQC_EXPIRED = "X-Pqc-Session-Expired";

    private final RegistryProperties props;
    private final RegistryPqcTransportService pqc;
    private final ObjectMapper mapper;

    public RegistryPqcTransportFilter(RegistryProperties props,
                                      RegistryPqcTransportService pqc,
                                      ObjectMapper mapper) {
        this.props = props;
        this.pqc = pqc;
        this.mapper = mapper;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest req = exchange.getRequest();
        if (req.getMethod() == HttpMethod.OPTIONS) {
            return chain.filter(exchange);
        }
        String path = req.getURI().getPath();
        if (!path.startsWith("/v1/ops/")) {
            return chain.filter(exchange);
        }
        boolean strict = props.isStrictPqcOnly();
        exchange.getResponse().getHeaders().set(HEADER_PQC_POLICY, strict ? "STRICT_PQC_ONLY" : "DUAL_TRACK");

        if ("/v1/ops/pqc/public-key".equals(path) && req.getMethod() == HttpMethod.GET) {
            return writeJson(exchange.getResponse(), HttpStatus.OK, RegistryResult.ok(pqc.publicKeyBundle()));
        }
        if ("/v1/ops/pqc/session".equals(path) && req.getMethod() == HttpMethod.POST) {
            return DataBufferUtils.join(req.getBody())
                    .map(this::readAndRelease)
                    .defaultIfEmpty(new byte[0])
                    .flatMap(raw -> {
                        if (raw.length == 0) {
                            return writeJson(exchange.getResponse(), HttpStatus.BAD_REQUEST, RegistryResult.fail(400, "握手请求体不能为空"));
                        }
                        try {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> body = mapper.readValue(raw, Map.class);
                            String kemCt = body.get("kemCt") == null ? "" : String.valueOf(body.get("kemCt"));
                            return writeJson(exchange.getResponse(), HttpStatus.OK, RegistryResult.ok(pqc.establishSession(kemCt)));
                        } catch (Exception e) {
                            return writeJson(exchange.getResponse(), HttpStatus.BAD_REQUEST, RegistryResult.fail(400, e.getMessage()));
                        }
                    });
        }

        String sid = trim(req.getHeaders().getFirst(HEADER_PQC_SID));
        String msgEnc = trim(req.getHeaders().getFirst(HEADER_MSG_ENCRYPT));
        String pqcAccept = trim(req.getHeaders().getFirst(HEADER_PQC_ACCEPT));
        boolean reqEncrypted = "pqc-v1".equalsIgnoreCase(msgEnc);
        boolean wantsRespEnc = reqEncrypted || "pqc-v1".equalsIgnoreCase(pqcAccept);

        if (strict && (!wantsRespEnc || sid.isEmpty())) {
            return writeJson(exchange.getResponse(), HttpStatus.UPGRADE_REQUIRED,
                    RegistryResult.fail(42601, "当前处于 STRICT_PQC_ONLY 抗量子严格单轨模式，已拒绝明文请求，请经 ML-KEM-768+ML-DSA-65 量子隧道访问"));
        }
        if (!reqEncrypted && !wantsRespEnc) {
            return chain.filter(exchange);
        }
        if (sid.isEmpty() || pqc.resolveSessionSecret(sid) == null) {
            exchange.getResponse().getHeaders().set(HEADER_PQC_EXPIRED, "true");
            return writeJson(exchange.getResponse(), HttpStatus.PRECONDITION_REQUIRED,
                    RegistryResult.fail(428, "后量子传输会话已失效，请重新握手"));
        }

        ServerHttpResponse wrappedResp = wrapResponseForEncryption(exchange.getResponse(), sid);

        if (!reqEncrypted) {
            if (strict) {
                // STRICT_PQC_ONLY 下：即便携带 X-Pqc-Sid，若发送了非空明文请求体依然强制 426 拒绝（允许无 body 的 GET/DELETE/POST）
                return DataBufferUtils.join(req.getBody())
                        .map(this::readAndRelease)
                        .defaultIfEmpty(new byte[0])
                        .flatMap(raw -> {
                            if (raw.length > 0) {
                                return writeJson(exchange.getResponse(), HttpStatus.UPGRADE_REQUIRED,
                                        RegistryResult.fail(42601, "STRICT_PQC_ONLY 严格单轨模式禁止发送明文请求体"));
                            }
                            return chain.filter(exchange.mutate().response(wrappedResp).build());
                        });
            }
            return chain.filter(exchange.mutate().response(wrappedResp).build());
        }

        return DataBufferUtils.join(req.getBody())
                .map(this::readAndRelease)
                .defaultIfEmpty(new byte[0])
                .flatMap(raw -> {
                    byte[] decrypted;
                    try {
                        if (raw.length == 0) {
                            decrypted = new byte[0];
                        } else {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> env = mapper.readValue(raw, Map.class);
                            String nonce = env.get("nonce") == null ? null : String.valueOf(env.get("nonce"));
                            String ct = env.get("ciphertext") == null ? null : String.valueOf(env.get("ciphertext"));
                            decrypted = pqc.decryptRequest(sid, nonce, ct);
                        }
                    } catch (RegistryPqcTransportService.SessionExpiredException se) {
                        exchange.getResponse().getHeaders().set(HEADER_PQC_EXPIRED, "true");
                        return writeJson(exchange.getResponse(), HttpStatus.PRECONDITION_REQUIRED,
                                RegistryResult.fail(428, se.getMessage()));
                    } catch (Exception e) {
                        return writeJson(exchange.getResponse(), HttpStatus.BAD_REQUEST,
                                RegistryResult.fail(400, e.getMessage()));
                    }

                    ServerHttpRequest wrappedReq = wrapRequestWithDecryptedBody(req, exchange.getResponse(), decrypted);
                    return chain.filter(exchange.mutate().request(wrappedReq).response(wrappedResp).build());
                });
    }

    private ServerHttpRequest wrapRequestWithDecryptedBody(ServerHttpRequest req, ServerHttpResponse resp, byte[] plain) {
        HttpHeaders newHeaders = new HttpHeaders();
        newHeaders.putAll(req.getHeaders());
        newHeaders.setContentLength(plain.length);
        newHeaders.setContentType(MediaType.APPLICATION_JSON);
        return new ServerHttpRequestDecorator(req) {
            @Override
            public HttpHeaders getHeaders() {
                return newHeaders;
            }

            @Override
            public Flux<DataBuffer> getBody() {
                if (plain.length == 0) return Flux.empty();
                return Flux.just(resp.bufferFactory().wrap(plain));
            }
        };
    }

    private ServerHttpResponse wrapResponseForEncryption(ServerHttpResponse orig, String sid) {
        return new ServerHttpResponseDecorator(orig) {
            @Override
            public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
                return DataBufferUtils.join(Flux.from(body)).flatMap(buf -> {
                    byte[] plain = readAndRelease(buf);
                    try {
                        Map<String, Object> env = pqc.encryptResponse(sid, plain);
                        byte[] outBytes = mapper.writeValueAsBytes(env);
                        HttpHeaders h = getDelegate().getHeaders();
                        h.setContentType(MediaType.APPLICATION_JSON);
                        h.setContentLength(outBytes.length);
                        h.set(HEADER_MSG_ENCRYPT, "pqc-v1");
                        h.set(HEADER_PQC_CIPHER, "ML-KEM-768+AES-256-GCM");
                        h.set(HEADER_PQC_VERIFIED, "true");
                        return getDelegate().writeWith(Mono.just(getDelegate().bufferFactory().wrap(outBytes)));
                    } catch (Exception e) {
                        return getDelegate().writeWith(Mono.just(getDelegate().bufferFactory().wrap(plain)));
                    }
                });
            }

            @Override
            public Mono<Void> writeAndFlushWith(Publisher<? extends Publisher<? extends DataBuffer>> body) {
                return writeWith(Flux.from(body).flatMapSequential(p -> p));
            }
        };
    }

    private byte[] readAndRelease(DataBuffer buf) {
        byte[] raw = new byte[buf.readableByteCount()];
        buf.read(raw);
        DataBufferUtils.release(buf);
        return raw;
    }

    private Mono<Void> writeJson(ServerHttpResponse resp, HttpStatus status, Object payload) {
        resp.setStatusCode(status);
        resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] bytes;
        try {
            bytes = mapper.writeValueAsBytes(payload);
        } catch (Exception e) {
            bytes = "{\"code\":500,\"message\":\"serialize error\"}".getBytes(StandardCharsets.UTF_8);
        }
        resp.getHeaders().setContentLength(bytes.length);
        return resp.writeWith(Mono.just(resp.bufferFactory().wrap(bytes)));
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
