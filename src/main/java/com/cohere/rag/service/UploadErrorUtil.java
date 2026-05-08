package com.cohere.rag.service;

public final class UploadErrorUtil {

    private static final String RATE_LIMIT_MESSAGE =
            "Upload is taking longer because the AI provider is rate-limiting requests. Please wait a moment and try again.";
    private static final String GENERIC_MESSAGE =
            "Upload processing failed. Please try again.";

    private UploadErrorUtil() {
    }

    public static String toUserMessage(Throwable throwable) {
        if (throwable == null) {
            return GENERIC_MESSAGE;
        }

        Throwable current = throwable;
        while (current != null) {
            String message = current.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase();
                if (normalized.contains("toomanyrequestserror")
                        || normalized.contains("rate limit")
                        || normalized.contains("rate-limit")
                        || normalized.contains("429")) {
                    return RATE_LIMIT_MESSAGE;
                }
            }
            current = current.getCause();
        }

        return GENERIC_MESSAGE;
    }
}
