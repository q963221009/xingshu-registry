package com.dwl.registry.controller;

import com.dwl.registry.model.RegistryResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class RegistryExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public RegistryResult<Void> handleBadRequest(IllegalArgumentException e) {
        return RegistryResult.fail(400, e.getMessage());
    }
}
