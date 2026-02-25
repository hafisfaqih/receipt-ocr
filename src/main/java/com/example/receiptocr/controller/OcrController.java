package com.example.receiptocr.controller;

import com.example.receiptocr.dto.ReceiptResult;
import com.example.receiptocr.exception.OcrProviderException;
import com.example.receiptocr.service.ReceiptOcrService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.Set;

@RestController
public class OcrController {

    private static final Logger log = LoggerFactory.getLogger(OcrController.class);

    private static final Set<String> SUPPORTED_MIME_TYPES = Set.of(
            "image/jpeg", "image/jpg", "image/png", "application/pdf"
    );

    private final ReceiptOcrService ocrService;

    public OcrController(ReceiptOcrService ocrService) {
        this.ocrService = ocrService;
    }

    // ─────────────────────────────────────────────────────────────────────────

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    // ─────────────────────────────────────────────────────────────────────────

    @PostMapping(
            value    = "/api/ocr/receipt",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ReceiptResult> processReceipt(
            @RequestParam("file") MultipartFile file) throws Exception {

        // 1. Validate file presence
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("FILE_EMPTY");
        }

        // 2. Validate MIME type
        String contentType = file.getContentType();
        if (contentType == null || !SUPPORTED_MIME_TYPES.contains(contentType.toLowerCase())) {
            throw new UnsupportedMediaTypeException(contentType);
        }

        // 3. Delegate to service; wrap external errors
        try {
            log.info("Processing receipt: originalFilename={}, contentType={}, size={}",
                    file.getOriginalFilename(), contentType, file.getSize());
            ReceiptResult result = ocrService.parse(file);
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException | UnsupportedMediaTypeException e) {
            throw e; // handled by GlobalExceptionHandler
        } catch (Exception e) {
            throw new OcrProviderException(e.getMessage(), e);
        }
    }

    // ─── Inner marker exception ───────────────────────────────────────────────

    /** Thrown when the uploaded file's MIME type is not supported. */
    public static class UnsupportedMediaTypeException extends RuntimeException {
        private final String mimeType;
        public UnsupportedMediaTypeException(String mimeType) {
            super("Unsupported MIME type: " + mimeType);
            this.mimeType = mimeType;
        }
        public String getMimeType() { return mimeType; }
    }
}
