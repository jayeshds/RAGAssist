package com.cohere.rag.controller;

public class UploadRequestException extends RuntimeException {

    public UploadRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
