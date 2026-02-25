package com.example.receiptocr.service;

import com.example.receiptocr.dto.ReceiptDto;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

public interface ReceiptService {

    ReceiptDto createDraftFromOcr(MultipartFile file) throws Exception;

    ReceiptDto getReceipt(UUID id);

    ReceiptDto updateDraft(UUID id, ReceiptDto updated);

    ReceiptDto confirm(UUID id);
}
