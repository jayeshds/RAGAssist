package com.cohere.rag.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class OCRService {

    private final String ocrCommand;
    private final String ocrLanguage;
    private final int pageSegmentationMode;
    private final String tessdataPrefix;
    private final ProcessExecutor processExecutor;

    public OCRService(
            @Value("${app.ocr.command:tesseract}") String ocrCommand,
            @Value("${app.ocr.language:eng}") String ocrLanguage,
            @Value("${app.ocr.page-segmentation-mode:3}") int pageSegmentationMode,
            @Value("${app.ocr.tessdata-prefix:}") String tessdataPrefix,
            ProcessExecutor processExecutor) {
        this.ocrCommand = ocrCommand;
        this.ocrLanguage = ocrLanguage;
        this.pageSegmentationMode = pageSegmentationMode;
        this.tessdataPrefix = tessdataPrefix;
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
        resolveTessdataPrefix().ifPresent(prefix -> environment.put("TESSDATA_PREFIX", prefix));

        try {
            ProcessExecutor.ProcessResult result = processExecutor.execute(command, environment);
            if (result.exitCode() != 0) {
                throw new RuntimeException("Tesseract OCR failed: " + buildFailureMessage(result.stderr()));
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

    private String buildFailureMessage(String stderr) {
        String sanitized = sanitizeError(stderr);
        if (!mentionsMissingLanguageData(sanitized)) {
            return sanitized;
        }

        StringBuilder message = new StringBuilder(sanitized);
        message.append(" Configure app.ocr.tessdata-prefix or TESSDATA_PREFIX to a tessdata directory containing ");
        message.append(ocrLanguage);
        message.append(" traineddata files");

        List<String> candidates = candidateTessdataDirectories();
        if (!candidates.isEmpty()) {
            message.append(". Checked: ");
            message.append(String.join(", ", candidates));
        }

        return message.toString();
    }

    private boolean mentionsMissingLanguageData(String stderr) {
        String normalized = stderr == null ? "" : stderr.toLowerCase(Locale.ROOT);
        return normalized.contains("tessdata")
                || normalized.contains("traineddata")
                || normalized.contains("failed loading language")
                || normalized.contains("couldn't load any languages");
    }

    private java.util.Optional<String> resolveTessdataPrefix() {
        if (isValidTessdataDirectory(tessdataPrefix)) {
            return java.util.Optional.of(tessdataPrefix.trim());
        }

        String environmentPrefix = System.getenv("TESSDATA_PREFIX");
        if (isValidTessdataDirectory(environmentPrefix)) {
            return java.util.Optional.of(environmentPrefix.trim());
        }

        return candidateTessdataDirectories().stream()
                .filter(this::isValidTessdataDirectory)
                .findFirst();
    }

    private List<String> candidateTessdataDirectories() {
        List<String> candidates = new ArrayList<>();
        if (ocrCommand.startsWith("/snap/")) {
            String snapRoot = ocrCommand.replace("/bin/tesseract", "");
            candidates.add(snapRoot + "/current/usr/share/tesseract-ocr/5/tessdata");
            candidates.add(snapRoot + "/current/usr/local/share/tessdata");
            candidates.add(snapRoot + "/2507/usr/share/tesseract-ocr/5/tessdata");
            candidates.add(snapRoot + "/2507/usr/local/share/tessdata");
        }

        candidates.add("/usr/share/tesseract-ocr/5/tessdata");
        candidates.add("/usr/share/tesseract-ocr/4.00/tessdata");
        candidates.add("/usr/share/tessdata");
        candidates.add("/usr/local/share/tessdata");
        return candidates;
    }

    protected boolean isValidTessdataDirectory(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return false;
        }

        Path directory = Path.of(prefix.trim());
        if (!Files.isDirectory(directory)) {
            return false;
        }

        for (String language : ocrLanguage.split("\\+")) {
            String normalizedLanguage = language.trim();
            if (normalizedLanguage.isEmpty()) {
                continue;
            }

            Path trainedData = directory.resolve(normalizedLanguage + ".traineddata");
            if (!Files.isRegularFile(trainedData)) {
                return false;
            }
        }

        return true;
    }
}
