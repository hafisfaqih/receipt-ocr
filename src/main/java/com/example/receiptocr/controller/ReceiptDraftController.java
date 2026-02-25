package com.example.receiptocr.controller;

import com.example.receiptocr.dto.ReceiptDto;
import com.example.receiptocr.service.ReceiptService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/receipts")
public class ReceiptDraftController {

    private static final Logger log = LoggerFactory.getLogger(ReceiptDraftController.class);

    private static final Set<String> SUPPORTED_MIME_TYPES = Set.of(
            "image/jpeg", "image/jpg", "image/png", "application/pdf");

    
    private final ReceiptService receiptService;

    public ReceiptDraftController(ReceiptService receiptService) {
        this.receiptService = receiptService;
    }

    @PostMapping(value = "/draft:ocr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReceiptDto> createDraft(
            @RequestParam("file") MultipartFile file) throws Exception {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("FILE_EMPTY");
        }

        String contentType = file.getContentType();
        if (contentType == null || !SUPPORTED_MIME_TYPES.contains(contentType.toLowerCase())) {
            throw new OcrController.UnsupportedMediaTypeException(contentType);
        }

        log.info("Creating draft receipt via OCR: originalFilename={}, contentType={}, size={}",
                file.getOriginalFilename(), contentType, file.getSize());

        ReceiptDto draft = receiptService.createDraftFromOcr(file);
        return ResponseEntity.ok(draft);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ReceiptDto> getReceipt(@PathVariable UUID id) {
        ReceiptDto receipt = receiptService.getReceipt(id);
        return ResponseEntity.ok(receipt);
    }

    @PutMapping("/{id}")
    public ResponseEntity<ReceiptDto> updateDraft(
            @PathVariable UUID id,
            @RequestBody ReceiptDto updatedDto) {
        ReceiptDto receipt = receiptService.updateDraft(id, updatedDto);
        return ResponseEntity.ok(receipt);
    }

    @PostMapping("/{id}:confirm")
    public ResponseEntity<ReceiptDto> confirmReceipt(@PathVariable UUID id) {
        ReceiptDto receipt = receiptService.confirm(id);
        return ResponseEntity.ok(receipt);
    }
}
