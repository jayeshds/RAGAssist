package com.cohere.rag.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class OCRService {

    private final String ocrCommand;
    private final String ocrLanguage;
    private final int pageSegmentationMode;
    private final ProcessExecutor processExecutor;

    public OCRService(
            @Value("${app.ocr.command:tesseract}") String ocrCommand,
            @Value("${app.ocr.language:eng}") String ocrLanguage,
            @Value("${app.ocr.page-segmentation-mode:3}") int pageSegmentationMode,
            ProcessExecutor processExecutor) {
        this.ocrCommand = ocrCommand;
        this.ocrLanguage = ocrLanguage;
        this.pageSegmentationMode = pageSegmentationMode;
        this.processExecutor = processExecutor;
    }

    public String extractText(MultipartFile file) throws IOException {
        return extractText(file.getBytes(), file.getOriginalFilename());
    }

    public String extractText(byte[] imageBytes, String originalFilename) throws IOException {
        if (imageBytes == null || imageBytes.length == 0) {
            throw new IllegalArgumentException("Image is empty");
        }

        Path tempFile = Files.createTempFile("ragassist-ocr-", fileSuffix(originalFilename));
        try {
            Files.write(tempFile, imageBytes);
            return runTesseract(tempFile);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private String runTesseract(Path imagePath) throws IOException {
        List<String> command = List.of(
                ocrCommand,
                imagePath.toAbsolutePath().toString(),
                "stdout",
                "-l",
                ocrLanguage,
                "--psm",
                String.valueOf(pageSegmentationMode));

        Map<String, String> environment = new LinkedHashMap<>();
        if (ocrCommand.startsWith("/snap/")) {
            environment.put("XDG_RUNTIME_DIR", System.getProperty("java.io.tmpdir"));
        }

        try {
            ProcessExecutor.ProcessResult result = processExecutor.execute(command, environment);
            if (result.exitCode() != 0) {
                throw new RuntimeException("Tesseract OCR failed: " + sanitizeError(result.stderr()));
            }
            return result.stdout().trim();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Tesseract OCR interrupted", e);
        } catch (IOException e) {
            throw new RuntimeException("Tesseract OCR execution failed: " + e.getMessage(), e);
        }
    }

    private String fileSuffix(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return ".img";
        }

        int dotIndex = originalFilename.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == originalFilename.length() - 1) {
            return ".img";
        }

        String suffix = originalFilename.substring(dotIndex).toLowerCase(Locale.ROOT);
        return suffix.length() > 10 ? ".img" : suffix;
    }

    private String sanitizeError(String stderr) {
        if (stderr == null || stderr.isBlank()) {
            return "unknown error";
        }
        return stderr.strip().replaceAll("\\s+", " ");
    }
}
