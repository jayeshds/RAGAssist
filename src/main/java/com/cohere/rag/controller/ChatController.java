package com.cohere.rag.controller;

import com.cohere.rag.exception.UploadRequestException;
import com.cohere.rag.model.AnswerSourceInfo;
import com.cohere.rag.model.AnswerSourceItem;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.cohere.rag.service.OCRService;
import com.cohere.rag.service.RAGService;
import com.cohere.rag.service.UploadErrorUtil;
import com.cohere.rag.service.UploadProcessingService;
import com.cohere.rag.service.VectorStoreService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RestController
@RequestMapping("/api/rag")
@RequiredArgsConstructor
public class ChatController {

    private final RAGService ragService;
    private final VectorStoreService vectorStoreService;
    private final OCRService ocrService;
    private final UploadProcessingService uploadProcessingService;
    private final ObjectMapper objectMapper;

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @PreDestroy
    public void shutdownExecutor() {
        executor.shutdown();
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@RequestBody Map<String, Object> request) {
        String message = stringValue(request.get("message"), "");
        String tenantId = stringValue(request.get("tenantId"), "default");
        List<String> classIds = extractClassIds(request);

        SseEmitter emitter = new SseEmitter(300000L);
        executor.execute(() -> {
            try {
                var result = ragService.askStreamWithSourceInfo(message, tenantId, classIds);
                emitter.send(SseEmitter.event().data("__SOURCE__" + writeSourceInfo(result.sourceInfo())));
                if (result.fallbackMessage() != null && !result.fallbackMessage().isBlank()) {
                    emitter.send(SseEmitter.event().data(result.fallbackMessage()));
                    emitter.complete();
                    return;
                }
                Iterable<com.cohere.api.types.StreamedChatResponse> stream = result.stream();
                for (com.cohere.api.types.StreamedChatResponse event : stream) {
                    event.visit(new com.cohere.api.types.StreamedChatResponse.Visitor<Void>() {
                        @Override
                        public Void visitTextGeneration(com.cohere.api.types.ChatTextGenerationEvent textGeneration) {
                            try {
                                emitter.send(SseEmitter.event().data(textGeneration.getText()));
                            } catch (IOException e) {
                                // connection closed by client
                            }
                            return null;
                        }

                        @Override
                        public Void visitStreamStart(com.cohere.api.types.ChatStreamStartEvent streamStart) {
                            return null;
                        }

                        @Override
                        public Void visitSearchQueriesGeneration(
                                com.cohere.api.types.ChatSearchQueriesGenerationEvent searchQueriesGeneration) {
                            return null;
                        }

                        @Override
                        public Void visitSearchResults(com.cohere.api.types.ChatSearchResultsEvent searchResults) {
                            try {
                                emitter.send(SseEmitter.event().data("__SOURCE__" + writeSourceInfo(buildExternalSourceInfo(searchResults))));
                            } catch (IOException e) {
                                // connection closed by client
                            }
                            return null;
                        }

                        @Override
                        public Void visitCitationGeneration(
                                com.cohere.api.types.ChatCitationGenerationEvent citationGeneration) {
                            return null;
                        }

                        @Override
                        public Void visitToolCallsGeneration(
                                com.cohere.api.types.ChatToolCallsGenerationEvent toolCallsGeneration) {
                            return null;
                        }

                        @Override
                        public Void visitToolCallsChunk(com.cohere.api.types.ChatToolCallsChunkEvent toolCallsChunk) {
                            return null;
                        }

                        @Override
                        public Void visitStreamEnd(com.cohere.api.types.ChatStreamEndEvent streamEnd) {
                            return null;
                        }

                        @Override
                        public Void visitDebug(com.cohere.api.types.ChatDebugEvent debug) {
                            return null;
                        }

                        @Override
                        public Void _visitUnknown(Object o) {
                            return null;
                        }
                    });
                }
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    @PostMapping("/index")
    public Map<String, String> index(@RequestBody Map<String, String> request) {
        String content = request.get("content");
        String tenantId = request.getOrDefault("tenantId", "default");
        String classId = request.getOrDefault("classId", "common");
        vectorStoreService.addDocument(content, tenantId, classId);
        return Map.of("status", "Document indexed successfully");
    }

    @GetMapping("/class-ids")
    public Map<String, Object> classIds(
            @RequestParam(value = "tenantId", defaultValue = "default") String tenantId) {
        return Map.of(
                "tenantId", tenantId,
                "classIds", vectorStoreService.getClassIdsForTenant(tenantId));
    }

    @PostMapping("/upload-pdf")
    public Map<String, String> uploadPdf(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "tenantId", defaultValue = "default") String tenantId,
            @RequestParam(value = "classId", defaultValue = "common") String classId) throws IOException {
        Path tempFile = Files.createTempFile("ragassist-upload-", ".pdf");
        file.transferTo(tempFile);
        var job = uploadProcessingService.startPdfUpload(
                tempFile,
                file.getOriginalFilename(),
                tenantId,
                classId);
        return Map.of(
                "status", job.message(),
                "filename", String.valueOf(file.getOriginalFilename()),
                "jobId", job.jobId(),
                "state", job.state());
    }

    @GetMapping("/upload-status/{jobId}")
    public Map<String, String> uploadStatus(@PathVariable String jobId) {
        var job = uploadProcessingService.getStatus(jobId);
        return Map.of(
                "jobId", job.jobId(),
                "filename", String.valueOf(job.filename()),
                "state", job.state(),
                "status", job.message());
    }

    @PostMapping("/upload-image")
    public Map<String, String> uploadImage(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "tenantId", defaultValue = "default") String tenantId,
            @RequestParam(value = "classId", defaultValue = "common") String classId) throws IOException {
        try {
            String content = ocrService.extractText(file);
            vectorStoreService.indexLongText(content, file.getOriginalFilename(), tenantId, classId);
            return Map.of(
                    "status", "Image uploaded and indexed successfully",
                    "filename", String.valueOf(file.getOriginalFilename()),
                    "state", "completed");
        } catch (Exception e) {
            System.err.println("ERROR: Image upload failed for file: " + file.getOriginalFilename());
            e.printStackTrace();
            throw new UploadRequestException(UploadErrorUtil.toUserMessage(e), e);
        }
    }

    private String stringValue(Object value, String defaultValue) {
        if (value == null) {
            return defaultValue;
        }

        String text = String.valueOf(value).trim();
        return text.isEmpty() ? defaultValue : text;
    }

    private List<String> extractClassIds(Map<String, Object> request) {
        Object classIdsValue = request.get("classIds");
        LinkedHashSet<String> classIds = new LinkedHashSet<>();

        if (classIdsValue instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                String value = stringValue(item, "");
                if (!value.isEmpty()) {
                    classIds.add(value);
                }
            }
        } else if (classIdsValue != null && classIdsValue.getClass().isArray()) {
            Object[] array = (Object[]) classIdsValue;
            for (Object item : array) {
                String value = stringValue(item, "");
                if (!value.isEmpty()) {
                    classIds.add(value);
                }
            }
        }

        if (classIds.isEmpty()) {
            classIds.add(stringValue(request.get("classId"), "common"));
        }

        return new ArrayList<>(classIds);
    }

    private String writeSourceInfo(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize source info", e);
        }
    }

    private AnswerSourceInfo buildExternalSourceInfo(com.cohere.api.types.ChatSearchResultsEvent searchResults) {
        Map<String, AnswerSourceItem> uniqueSources = new LinkedHashMap<>();
        boolean[] hasExternalUrl = {false};

        searchResults.getDocuments().orElse(List.of()).forEach(document -> {
            String title = firstNonBlank(
                    document.get("title"),
                    document.get("source"),
                    document.get("name"),
                    document.get("url"),
                    "External source");
            String url = firstNonBlank(
                    document.get("url"),
                    document.get("source_url"),
                    document.get("link"),
                    null);
            if (url != null && !url.isBlank()) {
                hasExternalUrl[0] = true;
            }
            String key = (url != null && !url.isBlank()) ? url : title;
            uniqueSources.putIfAbsent(key, new AnswerSourceItem(title, url));
        });

        List<AnswerSourceItem> sources = new ArrayList<>(uniqueSources.values());
        if (!hasExternalUrl[0]) {
            return new AnswerSourceInfo(true, "RAG Pipeline", sources.size(), sources);
        }
        return new AnswerSourceInfo(false, "External Search", sources.size(), sources);
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
