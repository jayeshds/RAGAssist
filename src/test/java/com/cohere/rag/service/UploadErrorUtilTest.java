package com.cohere.rag.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UploadErrorUtilTest {

    @Test
    void mapsTooManyRequestsErrorToFriendlyMessage() {
        RuntimeException exception = new RuntimeException("TooManyRequestsError: rate limit exceeded");

        assertThat(UploadErrorUtil.toUserMessage(exception))
                .isEqualTo("Upload is taking longer because the AI provider is rate-limiting requests. Please wait a moment and try again.");
    }

    @Test
    void mapsUnknownErrorToGenericMessage() {
        RuntimeException exception = new RuntimeException("database unavailable");

        assertThat(UploadErrorUtil.toUserMessage(exception))
                .isEqualTo("Upload processing failed. Please try again.");
    }
}
