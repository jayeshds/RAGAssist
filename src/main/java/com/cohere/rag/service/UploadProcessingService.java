package com.cohere.rag.service;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
public class UploadProcessingService {

    private final PDFService pdfService;
    private final VectorStoreService vectorStoreService;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Map<String, UploadJobStatus> jobs = new ConcurrentHashMap<>();

    @Value("${app.pdf.upload.image-ocr-enabled:false}")
    private boolean imageOcrEnabled;

    public UploadProcessingService(PDFService pdfService, VectorStoreService vectorStoreService) {
        this.pdfService = pdfService;
        this.vectorStoreService = vectorStoreService;
    }

    public UploadJobStatus startPdfUpload(
            Path pdfPath,
            String originalFilename,
            String tenantId,
            String classId) {
        String jobId = UUID.randomUUID().toString();
        UploadJobStatus status = UploadJobStatus.processing(jobId, originalFilename);
        jobs.put(jobId, status);

        executor.submit(() -> {
            try {
                String content = pdfService.extractText(pdfPath.toFile(), imageOcrEnabled);
                vectorStoreService.indexLongText(content, originalFilename, tenantId, classId);
                jobs.put(jobId, UploadJobStatus.completed(jobId, originalFilename));
            } catch (Exception e) {
                System.err.println("ERROR: Upload job failed for file: " + originalFilename);
                e.printStackTrace();
                jobs.put(jobId, UploadJobStatus.failed(jobId, originalFilename, UploadErrorUtil.toUserMessage(e)));
            } finally {
                try {
                    Files.deleteIfExists(pdfPath);
                } catch (Exception deleteException) {
                    System.err.println("WARN: Failed to delete temp upload file: " + pdfPath + " - "
                            + deleteException.getMessage());
                }
            }
        });

        return status;
    }

    public UploadJobStatus getStatus(String jobId) {
        return jobs.getOrDefault(jobId, UploadJobStatus.notFound(jobId));
    }

    @PreDestroy
    public void shutdownExecutor() {
        executor.shutdown();
    }

    public record UploadJobStatus(String jobId, String filename, String state, String message) {
        static UploadJobStatus processing(String jobId, String filename) {
            return new UploadJobStatus(jobId, filename, "processing", "Upload complete. PDF indexing is running.");
        }

        static UploadJobStatus completed(String jobId, String filename) {
            return new UploadJobStatus(jobId, filename, "completed", "PDF uploaded and indexed successfully");
        }

        static UploadJobStatus failed(String jobId, String filename, String message) {
            return new UploadJobStatus(jobId, filename, "failed", message == null ? "Upload processing failed" : message);
        }

        static UploadJobStatus notFound(String jobId) {
            return new UploadJobStatus(jobId, null, "not_found", "Upload job not found");
        }
    }
}
