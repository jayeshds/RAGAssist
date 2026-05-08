package com.cohere.rag.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class UploadExceptionHandler {

    @ExceptionHandler(UploadRequestException.class)
    public org.springframework.http.ResponseEntity<Map<String, String>> handleUploadRequestException(
            UploadRequestException exception) {
        return org.springframework.http.ResponseEntity
                .status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("status", exception.getMessage()));
    }
}
