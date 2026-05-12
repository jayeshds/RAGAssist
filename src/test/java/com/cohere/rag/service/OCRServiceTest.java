package com.cohere.rag.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OCRServiceTest {

    @Test
    void extractsTextViaTesseractCommand() throws IOException {
        CapturingProcessExecutor processExecutor = new CapturingProcessExecutor(
                new ProcessExecutor.ProcessResult(0, "Hello OCR\n", ""));
        OCRService service = new OCRService("tesseract", "eng", 6, "", processExecutor);

        String text = service.extractText("sample".getBytes(), "receipt.png");

        assertThat(text).isEqualTo("Hello OCR");
        assertThat(processExecutor.command()).contains("tesseract", "stdout", "-l", "eng", "--psm", "6");
        assertThat(processExecutor.command().get(1)).endsWith(".png");
    }

    @Test
    void surfacesTesseractFailure() {
        CapturingProcessExecutor processExecutor = new CapturingProcessExecutor(
                new ProcessExecutor.ProcessResult(1, "", "language data missing"));
        OCRService service = new OCRService("tesseract", "eng", 3, "", processExecutor);

        assertThatThrownBy(() -> service.extractText("sample".getBytes(), "receipt.png"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("language data missing");
    }

    @Test
    void passesConfiguredTessdataPrefixToTesseract() throws IOException {
        CapturingProcessExecutor processExecutor = new CapturingProcessExecutor(
                new ProcessExecutor.ProcessResult(0, "Hello OCR\n", ""));
        OCRService service = new OCRService("tesseract", "eng", 3, "/tmp", processExecutor) {
            @Override
            protected boolean isValidTessdataDirectory(String prefix) {
                return "/tmp".equals(prefix);
            }
        };

        service.extractText("sample".getBytes(), "receipt.png");

        assertThat(processExecutor.environment()).containsEntry("TESSDATA_PREFIX", "/tmp");
    }

    private static final class CapturingProcessExecutor extends ProcessExecutor {
        private final ProcessResult result;
        private List<String> command;
        private Map<String, String> environment;

        private CapturingProcessExecutor(ProcessResult result) {
            this.result = result;
        }

        @Override
        public ProcessResult execute(List<String> command, Map<String, String> environment) {
            this.command = List.copyOf(command);
            this.environment = Map.copyOf(environment);
            return result;
        }

        private List<String> command() {
            return command;
        }

        private Map<String, String> environment() {
            return environment;
        }
    }
}
