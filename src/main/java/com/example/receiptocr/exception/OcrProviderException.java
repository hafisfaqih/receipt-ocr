package com.example.receiptocr.exception;

/**
 * Wraps any exception thrown by the downstream OCR provider (Google Document AI).
 */
public class OcrProviderException extends RuntimeException {

    public OcrProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
