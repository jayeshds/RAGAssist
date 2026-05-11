package com.cohere.rag.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VectorStoreServiceTest {

    @Test
    void removesNullBytesAndControlCharactersButKeepsGujaratiText() {
        String sanitized = VectorStoreService.sanitizeText("વિદ્યાર્થી\u0000 માહિતી\u0007 પાનું\t#1\n");

        assertThat(sanitized).isEqualTo("વિદ્યાર્થી માહિતી પાનું\t#1");
    }
}
