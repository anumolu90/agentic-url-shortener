package com.schwab.agentic.shortener.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QrCodeServiceTest {

    private final QrCodeService service = new QrCodeService();

    @Test
    void generatesNonEmptyValidPng() {
        byte[] png = service.generatePng("https://short.ly/abc1234");

        assertThat(png).isNotEmpty();
        assertThat(png[0]).isEqualTo((byte) 0x89);
        assertThat(png[1]).isEqualTo((byte) 'P');
        assertThat(png[2]).isEqualTo((byte) 'N');
        assertThat(png[3]).isEqualTo((byte) 'G');
    }

    @Test
    void respectsRequestedSize() {
        byte[] small = service.generatePng("https://short.ly/xyz", 64);
        byte[] large = service.generatePng("https://short.ly/xyz", 512);
        assertThat(large.length).isGreaterThan(small.length);
    }
}
