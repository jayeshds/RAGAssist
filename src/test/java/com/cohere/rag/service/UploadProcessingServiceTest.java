package com.cohere.rag.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class UploadProcessingServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void usesFastPdfPathWithoutOcrByDefault() throws Exception {
        StubPdfService pdfService = new StubPdfService();
        StubVectorStoreService vectorStoreService = new StubVectorStoreService();
        UploadProcessingService service = new UploadProcessingService(pdfService, vectorStoreService);
        ReflectionTestUtils.setField(service, "imageOcrEnabled", false);

        Path pdfPath = Files.createTempFile(tempDir, "sample-", ".pdf");
        Files.writeString(pdfPath, "pdf");

        var job = service.startPdfUpload(pdfPath, "sample.pdf", "tenant", "class-a");
        waitForCompletion(service, job.jobId());

        assertThat(pdfService.lastRunImageOcr).isFalse();
        assertThat(vectorStoreService.lastIndexedTitle).isEqualTo("sample.pdf");
        assertThat(Files.exists(pdfPath)).isFalse();
        service.shutdownExecutor();
    }

    @Test
    void usesConfiguredOcrWhenEnabledGlobally() throws Exception {
        StubPdfService pdfService = new StubPdfService();
        StubVectorStoreService vectorStoreService = new StubVectorStoreService();
        UploadProcessingService service = new UploadProcessingService(pdfService, vectorStoreService);
        ReflectionTestUtils.setField(service, "imageOcrEnabled", true);

        Path pdfPath = Files.createTempFile(tempDir, "scanned-", ".pdf");
        Files.writeString(pdfPath, "pdf");

        var job = service.startPdfUpload(pdfPath, "scanned.pdf", "tenant", "class-a");
        waitForCompletion(service, job.jobId());

        assertThat(pdfService.lastRunImageOcr).isTrue();
        service.shutdownExecutor();
    }

    private void waitForCompletion(UploadProcessingService service, String jobId) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            var status = service.getStatus(jobId);
            if (!"processing".equals(status.state())) {
                assertThat(status.state()).isEqualTo("completed");
                return;
            }
            Thread.sleep(20);
        }

        throw new AssertionError("Upload job did not complete in time");
    }

    private static final class StubPdfService extends PDFService {

        private boolean lastRunImageOcr;

        private StubPdfService() {
            super(null);
        }

        @Override
        public String extractText(File file, boolean runImageOcr) {
            lastRunImageOcr = runImageOcr;
            return "indexed content";
        }
    }

    private static final class StubVectorStoreService extends VectorStoreService {

        private String lastIndexedTitle;

        private StubVectorStoreService() {
            super(new CohereService(), null, null);
        }

        @Override
        public void indexLongText(String text, String title, String tenantId, String classId) {
            lastIndexedTitle = title;
        }
    }
}
