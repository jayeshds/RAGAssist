package com.cohere.rag.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PDFServiceTest {

    @Test
    void recognizesGarbageTextProducedByLegacyGujaratiPdfFonts() {
        String garbled = "Sd%I]8ZGF| 5lZR| V[!P! Sd%I]8Z X)| K[ mo ] Sd%I]8ZGF| 5lZR|";

        assertThat(PDFService.looksLikeGarbledLegacyFontText(garbled)).isTrue();
        assertThat(PDFService.shouldForceOcr(garbled)).isTrue();
        assertThat(PDFService.shouldUsePdfText(garbled)).isFalse();
    }

    @Test
    void keepsValidGujaratiPdfText() {
        String gujarati = "કમ્પ્યુટરનો પરિચય શરૂ કરતા પહેલા આપણે વિશ્વમાં આજ કમ્પ્યુટરની અસર સમજવી પડશે.";

        assertThat(PDFService.looksLikeGarbledLegacyFontText(gujarati)).isFalse();
        assertThat(PDFService.shouldUsePdfText(gujarati)).isTrue();
    }

    @Test
    void keepsValidEnglishPdfText() {
        String english = "Computer fundamentals introduce the role of hardware, software, and data processing.";

        assertThat(PDFService.looksLikeGarbledLegacyFontText(english)).isFalse();
        assertThat(PDFService.shouldUsePdfText(english)).isTrue();
    }

    @Test
    void rejectsLegacyGujaratiEncodedText() {
        String legacyGujarati = "Sd%I]8ZGF[ 5lZR|I X~ SZTF 5C[,F TDFZ[ lJ`JDF\\ VFH[ Sd%I]8;";

        assertThat(PDFService.looksLikeLegacyGujaratiEncoding(legacyGujarati)).isTrue();
        assertThat(PDFService.shouldForceOcr(legacyGujarati)).isTrue();
        assertThat(PDFService.shouldUsePdfText(legacyGujarati)).isFalse();
    }

    @Test
    void keepsShortReadableEnglishPdfText() {
        String shortEnglish = "Unit 1 Introduction";

        assertThat(PDFService.shouldForceOcr(shortEnglish)).isFalse();
        assertThat(PDFService.shouldUsePdfText(shortEnglish)).isTrue();
    }
}
