package com.example.receiptocr.exception;

import com.example.receiptocr.controller.OcrController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

        private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

        // ─── 400 Bad Request ─────────────────────────────────────────────────────

        @ExceptionHandler(IllegalArgumentException.class)
        public ResponseEntity<Map<String, String>> handleInvalidFile(IllegalArgumentException ex) {
                log.warn("Invalid file upload: {}", ex.getMessage());
                return ResponseEntity
                                .status(HttpStatus.BAD_REQUEST)
                                .body(Map.of(
                                                "error", "INVALID_FILE",
                                                "message", "File is empty"));
        }

        @ExceptionHandler(MissingServletRequestPartException.class)
        public ResponseEntity<Map<String, String>> handleMissingPart(MissingServletRequestPartException ex) {
                log.warn("Missing request part: {}", ex.getRequestPartName());
                return ResponseEntity
                                .status(HttpStatus.BAD_REQUEST)
                                .body(Map.of(
                                                "error", "INVALID_FILE",
                                                "message",
                                                "Required form field '" + ex.getRequestPartName() + "' is missing"));
        }

        // ─── 413 Payload Too Large ────────────────────────────────────────────────

        @ExceptionHandler(MaxUploadSizeExceededException.class)
        public ResponseEntity<Map<String, String>> handleMaxSizeExceeded(MaxUploadSizeExceededException ex) {
                log.warn("Upload size exceeded: {}", ex.getMessage());
                return ResponseEntity
                                .status(HttpStatus.PAYLOAD_TOO_LARGE)
                                .body(Map.of(
                                                "error", "FILE_TOO_LARGE",
                                                "message", "Maximum upload size exceeded (10 MB)"));
        }

        // ─── 415 Unsupported Media Type ───────────────────────────────────────────

        @ExceptionHandler(OcrController.UnsupportedMediaTypeException.class)
        public ResponseEntity<Map<String, String>> handleUnsupportedMediaType(
                        OcrController.UnsupportedMediaTypeException ex) {
                log.warn("Unsupported media type: {}", ex.getMimeType());
                return ResponseEntity
                                .status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                                .body(Map.of(
                                                "error", "UNSUPPORTED_MEDIA_TYPE",
                                                "message", "Only jpg/png/pdf supported"));
        }

        // ─── 502 Bad Gateway ─────────────────────────────────────────────────────

        @ExceptionHandler(OcrProviderException.class)
        public ResponseEntity<Map<String, String>> handleOcrProviderError(OcrProviderException ex) {
                log.error("Document AI provider error: {}", ex.getMessage(), ex);
                String brief = summarize(ex.getMessage());
                return ResponseEntity
                                .status(HttpStatus.BAD_GATEWAY)
                                .body(Map.of(
                                                "error", "OCR_PROVIDER_ERROR",
                                                "message", brief));
        }

        // ─── 404 Not Found ────────────────────────────────────────────────────────

        @ExceptionHandler(NoResourceFoundException.class)
        public ResponseEntity<Map<String, String>> handleNotFound(NoResourceFoundException ex) {
                // Silently return 404 — often triggered by browser/agent prefetch requests
                return ResponseEntity
                                .status(HttpStatus.NOT_FOUND)
                                .body(Map.of(
                                                "error", "NOT_FOUND",
                                                "message", ex.getMessage()));
        }

        @ExceptionHandler(java.util.NoSuchElementException.class)
        public ResponseEntity<Map<String, String>> handleNoSuchElement(java.util.NoSuchElementException ex) {
                log.warn("Resource not found: {}", ex.getMessage());
                return ResponseEntity
                                .status(HttpStatus.NOT_FOUND)
                                .body(Map.of(
                                                "error", "NOT_FOUND",
                                                "message", ex.getMessage()));
        }

        // ─── 409 Conflict ─────────────────────────────────────────────────────────

        @ExceptionHandler(IllegalStateException.class)
        public ResponseEntity<Map<String, String>> handleIllegalState(IllegalStateException ex) {
                log.warn("Invalid state operation: {}", ex.getMessage());
                return ResponseEntity
                                .status(HttpStatus.CONFLICT)
                                .body(Map.of(
                                                "error", "CONFLICT",
                                                "message", ex.getMessage()));
        }

        // ─── 405 Method Not Allowed ──────────────────────────────────────────────

        @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
        public ResponseEntity<Map<String, String>> handleMethodNotAllowed(
                        HttpRequestMethodNotSupportedException ex) {
                log.warn("Method not allowed: {}", ex.getMessage());
                return ResponseEntity
                                .status(HttpStatus.METHOD_NOT_ALLOWED)
                                .body(Map.of(
                                                "error", "METHOD_NOT_ALLOWED",
                                                "message", "Use POST with multipart/form-data and a 'file' field"));
        }

        // ─── 500 Internal Server Error (Server Configuration) ─────────────────────

        @ExceptionHandler(ConfigException.class)
        public ResponseEntity<Map<String, String>> handleConfigException(ConfigException ex) {
                log.error("Configuration error: {}", ex.getMessage());
                return ResponseEntity
                                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                                .body(Map.of(
                                                "error", "CONFIG_ERROR",
                                                "message", ex.getMessage()));
        }

        // ─── 500 Internal Server Error (catch-all) ────────────────────────────────

        @ExceptionHandler(Exception.class)
        public ResponseEntity<Map<String, String>> handleGeneric(Exception ex) {
                log.error("Unexpected error: {}", ex.getMessage(), ex);
                return ResponseEntity
                                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                                .body(Map.of(
                                                "error", "INTERNAL_ERROR",
                                                "message", "An unexpected error occurred"));
        }

        // ─── Helpers ──────────────────────────────────────────────────────────────

        private String summarize(String message) {
                if (message == null)
                        return "Unknown OCR provider error";
                // Trim to 200 chars to avoid leaking stack info in the response body
                return message.length() > 200 ? message.substring(0, 200) + "…" : message;
        }
}
