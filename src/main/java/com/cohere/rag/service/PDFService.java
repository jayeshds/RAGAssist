package com.cohere.rag.service;

import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.apache.pdfbox.cos.COSName;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PDFService {

    private final CohereService cohereService;
    private static final int OCR_PAGE_TEXT_THRESHOLD = 40;

    public String extractText(MultipartFile file) throws IOException {
        return extractText(file.getBytes(), true);
    }

    public String extractText(File file, boolean runImageOcr) throws IOException {
        try (PDDocument document = Loader.loadPDF(file)) {
            return extractText(document, runImageOcr);
        }
    }

    public String extractText(byte[] pdfBytes, boolean runImageOcr) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            return extractText(document, runImageOcr);
        }
    }

    private String extractText(PDDocument document, boolean runImageOcr) throws IOException {
        PDFTextStripper pageAwareStripper = new PDFTextStripper();
        pageAwareStripper.setSortByPosition(true);
        String fullText = pageAwareStripper.getText(document);
        if (!runImageOcr) {
            return fullText;
        }

        Map<Integer, String> pageTexts = extractPageTexts(document);
        StringBuilder combinedText = new StringBuilder(fullText.length() + 512);
        combinedText.append(fullText);

        for (int pageNumber = 1; pageNumber <= document.getNumberOfPages(); pageNumber++) {
            String pageText = pageTexts.getOrDefault(pageNumber, "");
            if (pageText.strip().length() > OCR_PAGE_TEXT_THRESHOLD) {
                continue;
            }

            appendOcrTextForPage(document.getPage(pageNumber - 1), pageNumber, combinedText);
        }
        return combinedText.toString();
    }

    private Map<Integer, String> extractPageTexts(PDDocument document) throws IOException {
        Map<Integer, String> pageTexts = new HashMap<>();
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setSortByPosition(true);

        for (int pageNumber = 1; pageNumber <= document.getNumberOfPages(); pageNumber++) {
            stripper.setStartPage(pageNumber);
            stripper.setEndPage(pageNumber);
            pageTexts.put(pageNumber, stripper.getText(document));
        }
        return pageTexts;
    }

    private void appendOcrTextForPage(PDPage page, int pageNumber, StringBuilder target) throws IOException {
        PDResources resources = page.getResources();
        if (resources == null) {
            return;
        }

        for (COSName name : resources.getXObjectNames()) {
            if (!resources.isImageXObject(name)) {
                continue;
            }

            PDImageXObject image = (PDImageXObject) resources.getXObject(name);
            try {
                if (image.getWidth() < 50 || image.getHeight() < 50) {
                    continue;
                }

                BufferedImage bufferedImage = image.getImage();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(bufferedImage, "png", baos);
                String base64Image = Base64.getEncoder().encodeToString(baos.toByteArray());

                String ocrResult = cohereService.extractTextFromImage(base64Image);
                if (ocrResult != null && !ocrResult.isBlank()) {
                    target.append("\n--- [Detected Image on Page ").append(pageNumber)
                            .append(" OCR Content] ---\n")
                            .append(ocrResult).append("\n---\n");
                }
            } catch (Exception e) {
                System.err.println("WARN: Failed to extract/OCR image on page " + pageNumber + ": " + e.getMessage());
            }
        }
    }
}
