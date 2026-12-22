package com.dwl.registry.client.configdata;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式配置热监听注解：标注在 Spring Bean 方法上（方法可接收 0 个参数、{@code String content} 或 {@code ConfigPayload}），
 * 当目标配置通过 gRPC 毫秒推送变更时自动触发回调。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RegistryConfigListener {
    /** 监听的配置 dataId（如 app-prod.yml / feature-rules.json） */
    String dataId();

    /** 配置分组（留空默认取 dwl.registry.group-name） */
    String group() default "";
}
