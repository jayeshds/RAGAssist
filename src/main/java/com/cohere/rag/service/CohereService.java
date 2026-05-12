package com.cohere.rag.service;

import com.cohere.api.Cohere;
import com.cohere.api.requests.ChatRequest;
import com.cohere.api.requests.ChatStreamRequest;
import com.cohere.api.requests.EmbedRequest;
import com.cohere.api.types.*;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class CohereService {

    private static final String RESPONSE_FORMAT_INSTRUCTION = """
            You are a helpful AI assistant.
            Answer in the same language as the user's query.
            Keep the answer clean, readable, and well-structured.
            For explanatory answers, always use exactly this structure:
            First line: short title only
            Second section: one clear explanation paragraph with 2 to 4 sentences
            Third section: write exactly `Key Points`
            Then add 4 to 6 bullet points, each on its own new line, each starting with `- `
            Final section: write exactly `Summary:` followed by one short summary sentence
            Rules:
            - Do not use markdown headings like # or ##
            - Do not repeat the title inside the paragraph
            - Do not combine multiple points into one bullet
            - Do not write long bullet paragraphs
            - Keep each bullet short, specific, and easy to scan
            """;

    private static final String RAG_RESPONSE_FORMAT_INSTRUCTION = """
            You are a helpful AI assistant.
            Answer using only the provided documents.
            If the answer is present in the documents, give a clear answer based only on that content.
            Do not use outside knowledge while document context is being used.
            Answer in the same language as the user's query.
            Keep the answer clean, readable, and well-structured.
            For explanatory answers, always use exactly this structure:
            First line: short title only
            Second section: one clear explanation paragraph with 2 to 4 sentences based only on the provided documents
            Third section: write exactly `Key Points`
            Then add 4 to 6 bullet points, each on its own new line, each starting with `- `
            Final section: write exactly `Summary:` followed by one short summary sentence
            Rules:
            - Do not use markdown headings like # or ##
            - Do not repeat the title inside the paragraph
            - Do not combine multiple points into one bullet
            - Do not write long bullet paragraphs
            - Keep each bullet short, specific, and easy to scan
            """;

    @Value("${cohere.api.key}")
    private String apiKey;

    @Value("${cohere.model:command-r-plus}")
    private String model;

    @Value("${app.cohere.embed.max-retries:4}")
    private int embedMaxRetries;

    @Value("${app.cohere.embed.initial-backoff-ms:2000}")
    private long embedInitialBackoffMs;

    private Cohere cohere;

    @PostConstruct
    public void init() {
        this.cohere = Cohere.builder().token(apiKey).build();
    }

    public List<List<Double>> getEmbeddings(List<String> texts, EmbedInputType inputType) {
        long backoffMs = Math.max(250L, embedInitialBackoffMs);

        for (int attempt = 0; attempt <= embedMaxRetries; attempt++) {
            try {
                EmbedResponse response = cohere.embed(
                        EmbedRequest.builder()
                                .texts(texts)
                                .model("embed-multilingual-v3.0")
                                .inputType(inputType)
                                .build());

                return response.getEmbeddingsFloats()
                        .map(EmbedFloatsResponse::getEmbeddings)
                        .orElse(Collections.emptyList());
            } catch (RuntimeException exception) {
                if (!isRateLimitError(exception) || attempt == embedMaxRetries) {
                    throw exception;
                }

                System.err.println("WARN: Cohere embed rate-limited. Retrying in " + backoffMs
                        + "ms (attempt " + (attempt + 1) + "/" + embedMaxRetries + ")");
                sleep(backoffMs);
                backoffMs *= 2;
            }
        }

        return Collections.emptyList();
    }

    public String chat(String message, List<Message> chatHistory, List<ChatConnector> connectors) {
        return cohere.chat(
                ChatRequest.builder()
                        .message(message)
                        .model(model)
                        .chatHistory(chatHistory)
                        .connectors(connectors)
                        .build())
                .getText();
    }

    public String chatGeneral(String message) {
        var response = cohere.chat(
                ChatRequest.builder()
                        .message(message)
                        .model(model)
                        .preamble(RESPONSE_FORMAT_INSTRUCTION)
                        .build());
        if (response == null || response.getText() == null) {
            throw new RuntimeException("Empty response from Cohere");
        }
        return response.getText();
    }

    public String chatWithContext(String message, List<Map<String, String>> documents) {
        return chatWithContext(message, documents, null);
    }

    public String chatWithContext(String message, List<Map<String, String>> documents, String answerLanguage) {
        System.out.println("DEBUG: Chatting with model: " + model);
        System.out.println("DEBUG: Context documents count: " + documents.size());
        var response = cohere.chat(
                ChatRequest.builder()
                        .message(buildLanguageAwareMessage(message, answerLanguage))
                        .model(model)
                        .preamble(RAG_RESPONSE_FORMAT_INSTRUCTION)
                        .documents(Optional.of(documents))
                        .build());
        if (response == null || response.getText() == null) {
            throw new RuntimeException("Empty response from Cohere");
        }
        return response.getText();
    }

    public Iterable<StreamedChatResponse> chatGeneralStream(String message) {
        System.out.println("DEBUG: Streaming general chat with model: " + model);
        return cohere.chatStream(
                com.cohere.api.requests.ChatStreamRequest.builder()
                        .message(message)
                        .model(model)
                        .preamble(RESPONSE_FORMAT_INSTRUCTION)
                        .build());
    }

    public Iterable<StreamedChatResponse> chatStream(String message, List<Map<String, String>> documents) {
        return chatStream(message, documents, null);
    }

    public Iterable<StreamedChatResponse> chatStream(String message, List<Map<String, String>> documents,
            String answerLanguage) {
        System.out.println("DEBUG: Streaming chat with model: " + model);
        return cohere.chatStream(
                ChatStreamRequest.builder()
                        .message(buildLanguageAwareMessage(message, answerLanguage))
                        .model(model)
                        .preamble(RAG_RESPONSE_FORMAT_INSTRUCTION)
                        .documents(Optional.of(documents))
                        .build());
    }

    private String buildLanguageAwareMessage(String message, String answerLanguage) {
        if (answerLanguage == null || answerLanguage.isBlank()) {
            return message;
        }

        return """
                The user's question is written in %s.
                Answer only in %s.
                Do not translate the final answer into English.

                User question:
                %s
                """.formatted(answerLanguage, answerLanguage, message);
    }

    private boolean isRateLimitError(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            String message = current.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase();
                if (normalized.contains("429")
                        || normalized.contains("rate limit")
                        || normalized.contains("rate-limit")
                        || normalized.contains("too many requests")
                        || normalized.contains("toomanyrequestserror")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private void sleep(long durationMs) {
        try {
            Thread.sleep(durationMs);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while waiting to retry Cohere embed request", interruptedException);
        }
    }

    public String extractTextFromImage(String base64Image) {
        int maxRetries = 3;
        long retryDelayMs = 5000; // Start with 5s delay for 429s

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                // Proactive throttling: small delay before each OCR call to stay under 20
                // req/min
                if (attempt == 0) {
                    Thread.sleep(3000);
                }
                return performOcrRequest(base64Image);
            } catch (Exception e) {
                if (e.getMessage().contains("429") && attempt < maxRetries) {
                    System.out.println("WARN: Hit rate limit (429). Retrying in " + retryDelayMs + "ms... (Attempt "
                            + (attempt + 1) + "/" + maxRetries + ")");
                    try {
                        Thread.sleep(retryDelayMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException("OCR retry interrupted", ie);
                    }
                    retryDelayMs *= 2; // Exponential backoff
                } else {
                    System.err.println("ERROR: Cloud OCR failed after " + attempt + " retries: " + e.getMessage());
                    throw (e instanceof RuntimeException) ? (RuntimeException) e : new RuntimeException(e);
                }
            }
        }
        throw new RuntimeException("Failed to perform OCR after " + maxRetries + " retries");
    }

    private String performOcrRequest(String base64Image) throws java.io.IOException {
        System.out.println("DEBUG: Performing Cloud OCR using Cohere Vision (Direct API call)...");

        String json = String.format(
                """
                        {
                          "model": "command-a-vision-07-2025",
                          "messages": [
                            {
                              "role": "user",
                              "content": [
                                { "type": "text", "text": "Extract all the text from this image regardless of the language. Return ONLY the extracted text, no explanations." },
                                { "type": "image_url", "image_url": { "url": "data:image/png;base64,%s" } }
                              ]
                            }
                          ]
                        }
                        """,
                base64Image);

        okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
                .connectTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .build();
        okhttp3.RequestBody body = okhttp3.RequestBody.create(
                json, okhttp3.MediaType.get("application/json; charset=utf-8"));

        okhttp3.Request request = new okhttp3.Request.Builder()
                .url("https://api.cohere.com/v2/chat")
                .post(body)
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("Content-Type", "application/json")
                .build();

        try (okhttp3.Response response = client.newCall(request).execute()) {
            String responseBody = response.body() != null ? response.body().string() : "";

            if (!response.isSuccessful()) {
                if (response.code() == 429) {
                    throw new java.io.IOException("Cohere API returned 429: " + responseBody);
                }
                throw new java.io.IOException("Unexpected code " + response + ". Body: " + responseBody);
            }

            com.fasterxml.jackson.databind.JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(responseBody);

            StringBuilder sb = new StringBuilder();
            root.path("message").path("content").forEach(content -> {
                if ("text".equals(content.path("type").asText())) {
                    sb.append(content.path("text").asText()).append("\n");
                }
            });

            return sb.toString().trim();
        }
    }
}
