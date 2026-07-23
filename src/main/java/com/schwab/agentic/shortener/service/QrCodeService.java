package com.schwab.agentic.shortener.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Greenfield feature: on-demand QR code generation for a short URL, so
 * printed/offline media can carry a scannable link. Introduced end-to-end
 * (requirements -> design -> implementation -> test -> docs -> release)
 * via the orchestrator's greenfield scenario.
 */
@Service
public class QrCodeService {

    private static final int DEFAULT_SIZE = 256;

    public byte[] generatePng(String shortUrl) {
        return generatePng(shortUrl, DEFAULT_SIZE);
    }

    public byte[] generatePng(String shortUrl, int size) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(shortUrl, BarcodeFormat.QR_CODE, size, size);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(matrix, "PNG", out);
            return out.toByteArray();
        } catch (WriterException | IOException e) {
            throw new IllegalStateException("Failed to generate QR code for " + shortUrl, e);
        }
    }
}
