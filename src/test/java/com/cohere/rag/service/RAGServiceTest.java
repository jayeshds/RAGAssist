package com.cohere.rag.service;

import com.cohere.api.types.StreamedChatResponse;
import com.cohere.rag.model.Document;
import com.cohere.rag.model.StreamAnswerResult;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RAGServiceTest {

    @Test
    void returnsFriendlyMessageWhenPdfDoesNotContainAnswer() {
        StubCohereService cohereService = new StubCohereService();
        RAGService ragService = new RAGService(
                new StubVectorStoreService(List.of(Document.builder()
                        .content("Other content")
                        .score(0.12f)
                        .metadata(Map.of("source", "sample.pdf"))
                        .build())),
                cohereService);
        ReflectionTestUtils.setField(ragService, "minRelevanceScore", 0.35f);

        String answer = ragService.ask("missing", "tenant", List.of("class-a"));

        assertThat(answer)
                .isEqualTo("Sorry, I could not find this information in the uploaded doc. Please try another question or upload a doc with that detail.");
        assertThat(cohereService.chatWithContextCalled).isFalse();
        assertThat(cohereService.chatStreamCalled).isFalse();
    }

    @Test
    void returnsGujaratiFallbackMessageForGujaratiQuestion() {
        StubCohereService cohereService = new StubCohereService();
        RAGService ragService = new RAGService(
                new StubVectorStoreService(List.of()),
                cohereService);
        ReflectionTestUtils.setField(ragService, "minRelevanceScore", 0.35f);

        String answer = ragService.ask("ગુજરાતી પ્રશ્ન", "tenant", List.of("class-a"));

        assertThat(answer)
                .isEqualTo("માફ કરશો, અપલોડ કરેલા દસ્તાવેજમાં મને આ માહિતી મળી નથી. કૃપા કરીને બીજો પ્રશ્ન પૂછો અથવા આ માહિતી ધરાવતો દસ્તાવેજ અપલોડ કરો.");
        assertThat(cohereService.chatWithContextCalled).isFalse();
    }

    @Test
    void returnsFallbackStreamMessageWhenPdfDoesNotContainAnswer() {
        StubCohereService cohereService = new StubCohereService();
        RAGService ragService = new RAGService(
                new StubVectorStoreService(List.of()),
                cohereService);
        ReflectionTestUtils.setField(ragService, "minRelevanceScore", 0.35f);

        StreamAnswerResult result = ragService.askStreamWithSourceInfo("missing", "tenant", List.of("class-a"));

        assertThat(result.fallbackMessage())
                .isEqualTo("Sorry, I could not find this information in the uploaded doc. Please try another question or upload a doc with that detail.");
        assertThat(result.sourceInfo().label()).isEqualTo("Uploaded Doc");
        assertThat(result.sourceInfo().rag()).isTrue();
        assertThat(cohereService.chatWithContextCalled).isFalse();
        assertThat(cohereService.chatStreamCalled).isFalse();
    }

    @Test
    void passesDetectedGujaratiLanguageToModelWhenUsingDocumentContext() {
        StubCohereService cohereService = new StubCohereService();
        RAGService ragService = new RAGService(
                new StubVectorStoreService(List.of(Document.builder()
                        .content("ગુજરાતી સામગ્રી")
                        .score(0.91f)
                        .metadata(Map.of("source", "sample.pdf"))
                        .build())),
                cohereService);
        ReflectionTestUtils.setField(ragService, "minRelevanceScore", 0.35f);

        ragService.ask("ગુજરાતી પ્રશ્ન", "tenant", List.of("class-a"));

        assertThat(cohereService.chatWithContextCalled).isTrue();
        assertThat(cohereService.lastAnswerLanguage).isEqualTo("Gujarati");
    }

    private static final class StubVectorStoreService extends VectorStoreService {

        private final List<Document> documents;

        private StubVectorStoreService(List<Document> documents) {
            super(new CohereService(), null, null);
            this.documents = documents;
        }

        @Override
        public List<Document> findSimilar(String query, String tenantId, List<String> classIds, int limit) {
            return documents;
        }
    }

    private static final class StubCohereService extends CohereService {

        private boolean chatWithContextCalled;
        private boolean chatStreamCalled;
        private String lastAnswerLanguage;

        @Override
        public String chatWithContext(String message, List<Map<String, String>> documents) {
            chatWithContextCalled = true;
            return "unexpected";
        }

        @Override
        public String chatWithContext(String message, List<Map<String, String>> documents, String answerLanguage) {
            chatWithContextCalled = true;
            lastAnswerLanguage = answerLanguage;
            return "unexpected";
        }

        @Override
        public Iterable<StreamedChatResponse> chatStream(String message, List<Map<String, String>> documents) {
            chatStreamCalled = true;
            return List.of();
        }

        @Override
        public Iterable<StreamedChatResponse> chatStream(String message, List<Map<String, String>> documents,
                String answerLanguage) {
            chatStreamCalled = true;
            lastAnswerLanguage = answerLanguage;
            return List.of();
        }
    }
}
