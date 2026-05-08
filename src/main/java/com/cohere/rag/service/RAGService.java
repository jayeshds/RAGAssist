package com.cohere.rag.service;

import com.cohere.api.types.StreamedChatResponse;
import com.cohere.rag.model.AnswerSourceInfo;
import com.cohere.rag.model.AnswerSourceItem;
import com.cohere.rag.model.Document;
import com.cohere.rag.model.StreamAnswerResult;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RAGService {

    private static final String PDF_NO_ANSWER_MESSAGE_EN =
            "Sorry, I could not find this information in the uploaded doc. Please try another question or upload a doc with that detail.";
    private static final String PDF_NO_ANSWER_MESSAGE_HI =
            "माफ कीजिए, मुझे यह जानकारी अपलोड किए गए दस्तावेज़ में नहीं मिली। कृपया कोई दूसरा प्रश्न पूछें या वह जानकारी वाला दस्तावेज़ अपलोड करें।";
    private static final String PDF_NO_ANSWER_MESSAGE_GU =
            "માફ કરશો, અપલોડ કરેલા દસ્તાવેજમાં મને આ માહિતી મળી નથી. કૃપા કરીને બીજો પ્રશ્ન પૂછો અથવા આ માહિતી ધરાવતો દસ્તાવેજ અપલોડ કરો.";

    private final VectorStoreService vectorStoreService;
    private final CohereService cohereService;

    @Value("${app.rag.min-relevance-score:0.35}")
    private float minRelevanceScore;

    public String ask(String query, String tenantId, String classId) {
        return ask(query, tenantId, List.of(classId));
    }

    public String ask(String query, String tenantId, List<String> classIds) {
        long start = System.currentTimeMillis();
        QueryLanguage queryLanguage = detectQueryLanguage(query);
        
        // 1. Retrieve relevant contexts
        System.out.println("DEBUG: Starting retrieval for query: " + query);
        List<Document> similarDocs = vectorStoreService.findSimilar(query, tenantId, classIds, 5);
        long retrievalEnd = System.currentTimeMillis();
        System.out.println("DEBUG: Retrieval took: " + (retrievalEnd - start) + "ms");
        
        // 2. Format for Cohere (List<Map<String, String>>)
        List<Map<String, String>> cohereDocs = formatDocuments(similarDocs);
        long formatEnd = System.currentTimeMillis();

        boolean useDocumentContext = hasUsefulContext(similarDocs);

        if (!useDocumentContext) {
            return fallbackMessage(queryLanguage);
        }

        // 3. Generate response with PDF-backed RAG
        System.out.println("DEBUG: Starting Cohere generation with " + cohereDocs.size() + " docs");
        String response = cohereService.chatWithContext(query, cohereDocs, queryLanguage.modelLabel());
        long generationEnd = System.currentTimeMillis();
        System.out.println("DEBUG: Cohere generation took: " + (generationEnd - formatEnd) + "ms");
        System.out.println("DEBUG: Total request time: " + (generationEnd - start) + "ms");
        
        return response;
    }

    public Iterable<com.cohere.api.types.StreamedChatResponse> askStream(String query, String tenantId, String classId) {
        return askStream(query, tenantId, List.of(classId));
    }

    public Iterable<com.cohere.api.types.StreamedChatResponse> askStream(String query, String tenantId,
            List<String> classIds) {
        return askStreamWithSourceInfo(query, tenantId, classIds).stream();
    }

    public StreamAnswerResult askStreamWithSourceInfo(String query, String tenantId, List<String> classIds) {
        long start = System.currentTimeMillis();
        QueryLanguage queryLanguage = detectQueryLanguage(query);
        
        // 1. Retrieve relevant contexts
        System.out.println("DEBUG: Starting retrieval for streaming query: " + query);
        List<Document> similarDocs = vectorStoreService.findSimilar(query, tenantId, classIds, 5);
        long retrievalEnd = System.currentTimeMillis();
        System.out.println("DEBUG: Retrieval took: " + (retrievalEnd - start) + "ms");
        
        // 2. Format for Cohere
        List<Map<String, String>> cohereDocs = formatDocuments(similarDocs);
        boolean useDocumentContext = hasUsefulContext(similarDocs);
        AnswerSourceInfo sourceInfo = buildSourceInfo(similarDocs, useDocumentContext);

        if (!useDocumentContext) {
            return new StreamAnswerResult(List.of(), sourceInfo, fallbackMessage(queryLanguage));
        }

        // 3. Generate streaming response with PDF-backed RAG
        Iterable<StreamedChatResponse> stream = cohereService.chatStream(query, cohereDocs, queryLanguage.modelLabel());

        return new StreamAnswerResult(stream, sourceInfo, null);
    }

    private List<Map<String, String>> formatDocuments(List<Document> similarDocs) {
        return similarDocs.stream().map(doc -> {
            Map<String, String> map = new HashMap<>();
            map.put("text", doc.getContent());
            if (doc.getMetadata() != null) {
                map.putAll(doc.getMetadata());
            }
            return map;
        }).collect(Collectors.toList());
    }

    private boolean hasUsefulContext(List<Document> similarDocs) {
        if (similarDocs == null || similarDocs.isEmpty()) {
            System.out.println("DEBUG: No similar documents found in uploaded Doc. Returning friendly fallback message.");
            return false;
        }

        float bestScore = similarDocs.stream()
                .map(Document::getScore)
                .filter(score -> score != null)
                .max(Float::compare)
                .orElse(0.0f);

        System.out.println("DEBUG: Best retrieval score: " + bestScore + ", threshold: " + minRelevanceScore);
        return bestScore >= minRelevanceScore;
    }

    private AnswerSourceInfo buildSourceInfo(List<Document> similarDocs, boolean useDocumentContext) {
        if (!useDocumentContext) {
            return new AnswerSourceInfo(true, "Uploaded Doc", 0, List.of());
        }

        Set<String> distinctSources = new LinkedHashSet<>();
        for (Document document : similarDocs) {
            if (document.getMetadata() == null) {
                continue;
            }

            String source = document.getMetadata().get("source");
            if (source != null && !source.isBlank()) {
                distinctSources.add(source);
            }
        }

        List<AnswerSourceItem> sources = distinctSources.stream()
                .map(source -> new AnswerSourceItem(source, null))
                .toList();
        return new AnswerSourceInfo(true, "RAG Pipeline", sources.size(), sources);
    }

    private QueryLanguage detectQueryLanguage(String query) {
        if (query == null || query.isBlank()) {
            return QueryLanguage.ENGLISH;
        }

        for (int i = 0; i < query.length(); i++) {
            char ch = query.charAt(i);
            if (ch >= '\u0A80' && ch <= '\u0AFF') {
                return QueryLanguage.GUJARATI;
            }
            if (ch >= '\u0900' && ch <= '\u097F') {
                return QueryLanguage.HINDI;
            }
        }

        return QueryLanguage.ENGLISH;
    }

    private String fallbackMessage(QueryLanguage language) {
        return switch (language) {
            case GUJARATI -> PDF_NO_ANSWER_MESSAGE_GU;
            case HINDI -> PDF_NO_ANSWER_MESSAGE_HI;
            case ENGLISH -> PDF_NO_ANSWER_MESSAGE_EN;
        };
    }

    private enum QueryLanguage {
        ENGLISH("English"),
        HINDI("Hindi"),
        GUJARATI("Gujarati");

        private final String modelLabel;

        QueryLanguage(String modelLabel) {
            this.modelLabel = modelLabel;
        }

        public String modelLabel() {
            return modelLabel;
        }
    }
}
