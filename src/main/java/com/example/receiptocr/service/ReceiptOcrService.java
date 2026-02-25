package com.example.receiptocr.service;

import com.example.receiptocr.dto.ReceiptResult;
import org.springframework.web.multipart.MultipartFile;

public interface ReceiptOcrService {

    /**
     * Process a receipt/invoice image or PDF through Google Document AI
     * Expense Parser and return a structured ReceiptResult.
     *
     * @param file the uploaded receipt file (JPEG, PNG, or PDF)
     * @return parsed receipt data
     * @throws Exception on any processing failure
     */
    ReceiptResult parse(MultipartFile file) throws Exception;
}
