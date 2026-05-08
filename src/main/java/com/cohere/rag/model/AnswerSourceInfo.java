package com.cohere.rag.model;

import java.util.List;

public record AnswerSourceInfo(
        boolean rag,
        String label,
        int sourceCount,
        List<AnswerSourceItem> sources) {
}
