package com.cohere.rag.model;

import com.cohere.api.types.StreamedChatResponse;

public record StreamAnswerResult(
        Iterable<StreamedChatResponse> stream,
        AnswerSourceInfo sourceInfo,
        String fallbackMessage) {
}
