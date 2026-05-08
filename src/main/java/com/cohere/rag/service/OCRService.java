package com.cohere.rag.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Base64;

@Service
@RequiredArgsConstructor
public class OCRService {

    private final CohereService cohereService;

    public String extractText(MultipartFile file) throws IOException {
        System.out.println("DEBUG: Encoding image to Base64 for Cloud OCR...");
        byte[] fileContent = file.getBytes();
        String base64Image = Base64.getEncoder().encodeToString(fileContent);
        
        try {
            return cohereService.extractTextFromImage(base64Image);
        } catch (Exception e) {
            System.err.println("ERROR: Cloud OCR failed: " + e.getMessage());
            throw new RuntimeException("Failed to perform Cloud OCR via Cohere", e);
        }
    }
}
