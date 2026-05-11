package com.cohere.rag.service;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Component
public class ProcessExecutor {

    public ProcessResult execute(List<String> command, Map<String, String> environment)
            throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(environment);

        Process process = builder.start();
        String stdout;
        String stderr;
        try (var inputStream = process.getInputStream(); var errorStream = process.getErrorStream()) {
            stdout = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
            stderr = new String(errorStream.readAllBytes(), StandardCharsets.UTF_8);
        }

        int exitCode = process.waitFor();
        return new ProcessResult(exitCode, stdout, stderr);
    }

    public record ProcessResult(int exitCode, String stdout, String stderr) {
    }
}
