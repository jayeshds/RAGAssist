package com.cohere.rag.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Document {
    private String tenantId;
    private String classId;
    private String content;
    private Map<String, String> metadata;
    private List<Float> embedding;
    private Float score;
}
