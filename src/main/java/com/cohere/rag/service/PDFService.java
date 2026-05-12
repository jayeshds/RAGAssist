package com.cohere.rag.service;

import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PDFService {

    private final OCRService ocrService;
    private static final int OCR_PAGE_TEXT_THRESHOLD = 40;
    private static final int FORCED_OCR_RENDER_DPI = 200;
    private static final int MIN_IMAGE_WIDTH = 80;
    private static final int MIN_IMAGE_HEIGHT = 80;
    private static final int DOMINANT_IMAGE_MIN_WIDTH = 900;
    private static final int DOMINANT_IMAGE_MIN_HEIGHT = 1200;
    private static final int LEGACY_GUJARATI_SYMBOL_THRESHOLD = 8;
    private static final int LEGACY_GUJARATI_LATIN_THRESHOLD = 12;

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
        if (!runImageOcr) {
            PDFTextStripper pageAwareStripper = new PDFTextStripper();
            pageAwareStripper.setSortByPosition(true);
            return pageAwareStripper.getText(document);
        }

        Map<Integer, String> pageTexts = extractPageTexts(document);
        PDFRenderer renderer = new PDFRenderer(document);
        StringBuilder combinedText = new StringBuilder();

        for (int pageNumber = 1; pageNumber <= document.getNumberOfPages(); pageNumber++) {
            String pageText = pageTexts.getOrDefault(pageNumber, "");

            if (shouldUsePdfText(pageText)) {
                appendSection(combinedText, pageText);
                continue;
            }

            boolean forcedOcrPage = shouldForceOcr(pageText);
            if (!forcedOcrPage && pageText != null && !pageText.isBlank()) {
                appendSection(combinedText, pageText);
                continue;
            }

            String imageOcrText = extractTextFromPageImages(document.getPage(pageNumber - 1), pageNumber);
            if (imageOcrText != null && !imageOcrText.isBlank()) {
                appendSection(combinedText, imageOcrText);
                continue;
            }

            if (forcedOcrPage) {
                String pageOcrText = extractRenderedPageOcr(renderer, pageNumber);
                if (pageOcrText != null && !pageOcrText.isBlank()) {
                    appendSection(combinedText, pageOcrText);
                }
            }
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

    static boolean shouldUsePdfText(String pageText) {
        String normalized = pageText == null ? "" : pageText.strip();
        if (normalized.isEmpty()) {
            return false;
        }
        if (shouldForceOcr(normalized)) {
            return false;
        }
        return normalized.length() > OCR_PAGE_TEXT_THRESHOLD || hasUsableShortText(normalized);
    }

    static boolean shouldForceOcr(String pageText) {
        String normalized = pageText == null ? "" : pageText.strip();
        if (normalized.isEmpty()) {
            return false;
        }
        return looksLikeGarbledLegacyFontText(normalized) || looksLikeLegacyGujaratiEncoding(normalized);
    }

    static boolean looksLikeGarbledLegacyFontText(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }

        int gujaratiChars = 0;
        int latinLetters = 0;
        int suspiciousSymbols = 0;

        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current >= '\u0A80' && current <= '\u0AFF') {
                gujaratiChars++;
            } else if ((current >= 'a' && current <= 'z') || (current >= 'A' && current <= 'Z')) {
                latinLetters++;
            } else if ("[]{}|\\/%$#@^~`".indexOf(current) >= 0) {
                suspiciousSymbols++;
            }
        }

        return gujaratiChars == 0 && latinLetters >= 20 && suspiciousSymbols >= 5;
    }

    static boolean looksLikeLegacyGujaratiEncoding(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }

        int gujaratiChars = 0;
        int latinLetters = 0;
        int legacySymbols = 0;

        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current >= '\u0A80' && current <= '\u0AFF') {
                gujaratiChars++;
            } else if ((current >= 'a' && current <= 'z') || (current >= 'A' && current <= 'Z')) {
                latinLetters++;
            } else if ("[]\\|/%;~^`{}".indexOf(current) >= 0) {
                legacySymbols++;
            }
        }

        return gujaratiChars == 0
                && latinLetters >= LEGACY_GUJARATI_LATIN_THRESHOLD
                && legacySymbols >= LEGACY_GUJARATI_SYMBOL_THRESHOLD;
    }

    static boolean hasUsableShortText(String text) {
        int gujaratiChars = 0;
        int letterOrDigitCount = 0;
        int wordCount = 0;
        boolean insideWord = false;

        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current >= '\u0A80' && current <= '\u0AFF') {
                gujaratiChars++;
            }

            if (Character.isLetterOrDigit(current)) {
                letterOrDigitCount++;
                if (!insideWord) {
                    insideWord = true;
                    wordCount++;
                }
            } else {
                insideWord = false;
            }
        }

        if (gujaratiChars >= 4) {
            return true;
        }

        return letterOrDigitCount >= 10 && wordCount >= 2;
    }

    private String extractRenderedPageOcr(PDFRenderer renderer, int pageNumber) throws IOException {
        BufferedImage bufferedImage = renderer.renderImageWithDPI(pageNumber - 1, FORCED_OCR_RENDER_DPI);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(bufferedImage, "png", baos);
        return ocrService.extractText(baos.toByteArray(), "page-" + pageNumber + ".png");
    }

    private String extractTextFromPageImages(PDPage page, int pageNumber) throws IOException {
        PDResources resources = page.getResources();
        if (resources == null) {
            return "";
        }

        List<PageImageCandidate> candidates = collectImageCandidates(resources);
        if (candidates.isEmpty()) {
            return "";
        }

        StringBuilder imageText = new StringBuilder();
        for (PageImageCandidate candidate : selectImagesForOcr(candidates)) {
            PDImageXObject image = candidate.image();
            try {
                BufferedImage bufferedImage = image.getImage();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(bufferedImage, "png", baos);
                String ocrResult = ocrService.extractText(baos.toByteArray(), "page-" + pageNumber + ".png");
                if (ocrResult != null && !ocrResult.isBlank()) {
                    appendSection(imageText, ocrResult);
                }
            } catch (Exception e) {
                System.err.println("WARN: Failed to extract/OCR image on page " + pageNumber + ": " + e.getMessage());
            }
        }

        return imageText.toString();
    }

    private List<PageImageCandidate> collectImageCandidates(PDResources resources) throws IOException {
        List<PageImageCandidate> candidates = new ArrayList<>();
        for (COSName name : resources.getXObjectNames()) {
            if (!resources.isImageXObject(name)) {
                continue;
            }

            PDImageXObject image = (PDImageXObject) resources.getXObject(name);
            if (image.getWidth() < MIN_IMAGE_WIDTH || image.getHeight() < MIN_IMAGE_HEIGHT) {
                continue;
            }

            candidates.add(new PageImageCandidate(image, (long) image.getWidth() * image.getHeight()));
        }

        candidates.sort(Comparator.comparingLong(PageImageCandidate::area).reversed());
        return candidates;
    }

    private List<PageImageCandidate> selectImagesForOcr(List<PageImageCandidate> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }

        PageImageCandidate largest = candidates.get(0);
        long secondLargestArea = candidates.size() > 1 ? candidates.get(1).area() : 0L;
        boolean dominantPageImage = largest.image().getWidth() >= DOMINANT_IMAGE_MIN_WIDTH
                && largest.image().getHeight() >= DOMINANT_IMAGE_MIN_HEIGHT
                && largest.area() >= Math.max(1L, secondLargestArea * 4L);

        if (dominantPageImage) {
            return List.of(largest);
        }

        long largestArea = largest.area();
        List<PageImageCandidate> selected = new ArrayList<>();
        for (PageImageCandidate candidate : candidates) {
            if (candidate.area() * 10L >= largestArea) {
                selected.add(candidate);
            }
        }

        return selected.isEmpty() ? List.of(largest) : selected;
    }

    private record PageImageCandidate(PDImageXObject image, long area) {
    }

    private void appendSection(StringBuilder target, String text) {
        if (text == null) {
            return;
        }

        String normalized = text.strip();
        if (normalized.isEmpty()) {
            return;
        }

        if (!target.isEmpty()) {
            target.append("\n\n");
        }
        target.append(normalized);
    }
}
