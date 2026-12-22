package com.dwl.registry.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 独立统一 API 响应信封（零依赖 dwl-common，可完全独立部署）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RegistryResult<T> {
    private int code;
    private String message;
    private T data;

    public static <T> RegistryResult<T> ok(T data) {
        return new RegistryResult<>(200, "ok", data);
    }

    public static <T> RegistryResult<T> ok(String message, T data) {
        return new RegistryResult<>(200, message, data);
    }

    public static <T> RegistryResult<T> fail(int code, String message) {
        return new RegistryResult<>(code, message, null);
    }
}
