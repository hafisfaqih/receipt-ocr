package com.example.receiptocr.service;

import com.example.receiptocr.dto.ReceiptDto;
import com.example.receiptocr.dto.ReceiptItemDto;
import com.example.receiptocr.dto.ReceiptResult;
import com.example.receiptocr.dto.ReceiptItem;
import com.example.receiptocr.entity.AdjustmentType;
import com.example.receiptocr.entity.ItemKind;
import com.example.receiptocr.entity.ReceiptEntity;
import com.example.receiptocr.entity.ReceiptStatus;
import com.example.receiptocr.repository.ReceiptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class ReceiptServiceImpl implements ReceiptService {

    private final ReceiptOcrService ocrService;
    private final ReceiptRepository receiptRepository;

    public ReceiptServiceImpl(ReceiptOcrService ocrService,
            ReceiptRepository receiptRepository) {
        this.ocrService = ocrService;
        this.receiptRepository = receiptRepository;
    }

    @Override
    @Transactional
    public ReceiptDto createDraftFromOcr(MultipartFile file) throws Exception {
        // 1. Parse via Document AI
        ReceiptResult ocrResult = ocrService.parse(file);

        // 2. Map header and save ReceiptEntity
        ReceiptEntity receipt = new ReceiptEntity();
        receipt.setStatus(ReceiptStatus.DRAFT);
        receipt.setMerchantName(ocrResult.getMerchantName());
        try {
            if (ocrResult.getDate() != null && !ocrResult.getDate().isBlank()) {
                receipt.setDate(LocalDate.parse(ocrResult.getDate()));
            }
        } catch (DateTimeParseException ignored) {
        }
        receipt.setCurrency(ocrResult.getCurrency());
        receipt.setSubtotal(toBigDecimal(ocrResult.getSubtotal()));
        receipt.setTax(toBigDecimal(ocrResult.getTax()));
        receipt.setService(toBigDecimal(ocrResult.getService()));
        receipt.setDiscountTotal(toBigDecimal(ocrResult.getDiscountTotal()));
        receipt.setOtherFees(toBigDecimal(ocrResult.getOtherFees()));
        receipt.setTotal(toBigDecimal(ocrResult.getTotal()));

        // 3. Map items and attach them to receipt
        AtomicInteger sortOrderCounter = new AtomicInteger(0);
        List<ReceiptItemDto> items = new ArrayList<>();
        if (ocrResult.getItems() != null) {
            for (ReceiptItem ocrItem : ocrResult.getItems()) {
                mapOcrItemHierarchy(ocrItem, null, items, sortOrderCounter);
            }
        }
        receipt.setResponseData(items);

        // 4. Save to db
        receipt = receiptRepository.save(receipt);

        // 5. Return the constructed DTO
        return getReceipt(receipt.getId());
    }

    private void mapOcrItemHierarchy(ReceiptItem ocrItem, UUID parentId, List<ReceiptItemDto> items,
            AtomicInteger order) {
        ReceiptItemDto item = new ReceiptItemDto();
        item.setId(UUID.randomUUID());
        item.setParentId(parentId);
        item.setSortOrder(order.getAndIncrement());

        if ("ADJUSTMENT".equalsIgnoreCase(ocrItem.getKind())) {
            item.setKind(ItemKind.ADJUSTMENT);
            item.setAdjustmentType(mapAdjustmentType(ocrItem.getAdjustmentType()));
        } else {
            item.setKind(ItemKind.MAIN);
        }

        item.setName(ocrItem.getDescription());
        item.setQuantity(toBigDecimal(ocrItem.getQuantity()));
        item.setUnitPrice(toBigDecimal(ocrItem.getUnitPrice()));
        item.setPrice(toBigDecimal(ocrItem.getPrice()));
        item.setAmount(toBigDecimal(ocrItem.getAmount()));

        items.add(item);

        if (ocrItem.getChildren() != null) {
            for (ReceiptItem childOcr : ocrItem.getChildren()) {
                mapOcrItemHierarchy(childOcr, item.getId(), items, order);
            }
        }
    }

    private AdjustmentType mapAdjustmentType(String val) {
        if (val == null)
            return null;
        try {
            return AdjustmentType.valueOf(val.toUpperCase());
        } catch (IllegalArgumentException e) {
            return AdjustmentType.OTHER;
        }
    }

    private BigDecimal toBigDecimal(Double val) {
        return val == null ? null : BigDecimal.valueOf(val);
    }

    @Override
    @Transactional(readOnly = true)
    public ReceiptDto getReceipt(UUID id) {
        ReceiptEntity receipt = receiptRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Receipt not found: " + id));

        return mapToDto(receipt);
    }

    @Override
    @Transactional
    public ReceiptDto updateDraft(UUID id, ReceiptDto updated) {
        ReceiptEntity receipt = receiptRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Receipt not found: " + id));

        if (receipt.getStatus() != ReceiptStatus.DRAFT) {
            throw new IllegalStateException("Only DRAFT receipts can be updated");
        }

        // Update header
        receipt.setMerchantName(updated.getMerchantName());
        receipt.setDate(updated.getDate());
        receipt.setCurrency(updated.getCurrency());
        receipt.setSubtotal(updated.getSubtotal());
        receipt.setTax(updated.getTax());
        receipt.setService(updated.getService());
        receipt.setDiscountTotal(updated.getDiscountTotal());
        receipt.setOtherFees(updated.getOtherFees());
        receipt.setTotal(updated.getTotal());

        if (updated.getResponseData() != null) {
            for (ReceiptItemDto dtoItem : updated.getResponseData()) {
                if (dtoItem.getId() == null) {
                    dtoItem.setId(UUID.randomUUID());
                }
                if (dtoItem.getKind() == ItemKind.MAIN && (dtoItem.getName() == null || dtoItem.getName().isBlank())) {
                    throw new IllegalArgumentException("MAIN item name must not be blank");
                }
                if (dtoItem.getQuantity() != null && dtoItem.getQuantity().compareTo(BigDecimal.ZERO) < 0) {
                    throw new IllegalArgumentException("Quantity cannot be negative");
                }
            }
            receipt.setResponseData(updated.getResponseData());
        } else {
            receipt.setResponseData(new ArrayList<>());
        }

        receipt = receiptRepository.save(receipt);
        return getReceipt(id);
    }

    @Override
    @Transactional
    public ReceiptDto confirm(UUID id) {
        ReceiptEntity receipt = receiptRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Receipt not found: " + id));

        if (receipt.getStatus() == ReceiptStatus.CONFIRMED) {
            throw new IllegalStateException("Receipt is already confirmed");
        }

        receipt.setStatus(ReceiptStatus.CONFIRMED);
        receiptRepository.save(receipt);

        return getReceipt(id);
    }

    // --- Mapper methods ---

    private ReceiptDto mapToDto(ReceiptEntity entity) {
        ReceiptDto dto = new ReceiptDto();
        dto.setId(entity.getId());
        dto.setStatus(entity.getStatus());
        dto.setMerchantName(entity.getMerchantName());
        dto.setDate(entity.getDate());
        dto.setCurrency(entity.getCurrency());
        dto.setSubtotal(entity.getSubtotal());
        dto.setTax(entity.getTax());
        dto.setService(entity.getService());
        dto.setDiscountTotal(entity.getDiscountTotal());
        dto.setOtherFees(entity.getOtherFees());
        dto.setTotal(entity.getTotal());

        dto.setResponseData(entity.getResponseData() != null ? entity.getResponseData() : new ArrayList<>());

        return dto;
    }
}
