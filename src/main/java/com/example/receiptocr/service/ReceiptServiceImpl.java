package com.example.receiptocr.service;

import com.example.receiptocr.dto.ReceiptDto;
import com.example.receiptocr.dto.ReceiptItemDto;
import com.example.receiptocr.dto.ReceiptResult;
import com.example.receiptocr.dto.ReceiptItem;
import com.example.receiptocr.entity.AdjustmentType;
import com.example.receiptocr.entity.ItemKind;
import com.example.receiptocr.entity.ReceiptEntity;
import com.example.receiptocr.entity.ReceiptItemEntity;
import com.example.receiptocr.entity.ReceiptStatus;
import com.example.receiptocr.repository.ReceiptItemRepository;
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
    private final ReceiptItemRepository itemRepository;

    public ReceiptServiceImpl(ReceiptOcrService ocrService,
            ReceiptRepository receiptRepository,
            ReceiptItemRepository itemRepository) {
        this.ocrService = ocrService;
        this.receiptRepository = receiptRepository;
        this.itemRepository = itemRepository;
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

        receipt = receiptRepository.save(receipt);

        // 3. Map items and save them
        AtomicInteger sortOrderCounter = new AtomicInteger(0);
        if (ocrResult.getItems() != null) {
            for (ReceiptItem ocrItem : ocrResult.getItems()) {
                saveOcrItemHierarchy(ocrItem, null, receipt, sortOrderCounter);
            }
        }

        // 4. Return the constructed DTO
        return getReceipt(receipt.getId());
    }

    private void saveOcrItemHierarchy(ReceiptItem ocrItem, ReceiptItemEntity parent, ReceiptEntity receipt,
            AtomicInteger order) {
        ReceiptItemEntity item = new ReceiptItemEntity();
        item.setReceipt(receipt);
        item.setParentItem(parent);
        item.setSortOrder(order.getAndIncrement());

        // Basic mapping for kind and adjustmentType based on strings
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

        item = itemRepository.save(item);

        if (ocrItem.getChildren() != null) {
            for (ReceiptItem childOcr : ocrItem.getChildren()) {
                saveOcrItemHierarchy(childOcr, item, receipt, order);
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

        List<ReceiptItemEntity> items = itemRepository.findByReceiptIdOrderBySortOrderAsc(id);

        return mapToDto(receipt, items);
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

        receipt = receiptRepository.save(receipt);

        // Delete all old items and recreate
        itemRepository.deleteByReceiptId(id);

        AtomicInteger order = new AtomicInteger(0);
        if (updated.getItems() != null) {
            for (ReceiptItemDto dtoItem : updated.getItems()) {
                saveDtoItemHierarchy(dtoItem, null, receipt, order);
            }
        }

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

    private void saveDtoItemHierarchy(ReceiptItemDto dtoItem, ReceiptItemEntity parent, ReceiptEntity receipt,
            AtomicInteger order) {

        if (dtoItem.getKind() == ItemKind.MAIN && (dtoItem.getName() == null || dtoItem.getName().isBlank())) {
            throw new IllegalArgumentException("MAIN item name must not be blank");
        }
        if (dtoItem.getQuantity() != null && dtoItem.getQuantity().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Quantity cannot be negative");
        }

        ReceiptItemEntity item = new ReceiptItemEntity();
        item.setReceipt(receipt);
        item.setParentItem(parent);
        item.setSortOrder(order.getAndIncrement());

        item.setKind(dtoItem.getKind() != null ? dtoItem.getKind() : ItemKind.MAIN);
        item.setAdjustmentType(dtoItem.getAdjustmentType());
        item.setName(dtoItem.getName());
        item.setQuantity(dtoItem.getQuantity());
        item.setUnitPrice(dtoItem.getUnitPrice());
        item.setPrice(dtoItem.getPrice());
        item.setAmount(dtoItem.getAmount());

        item = itemRepository.save(item);

        if (dtoItem.getChildren() != null) {
            for (ReceiptItemDto childDto : dtoItem.getChildren()) {
                saveDtoItemHierarchy(childDto, item, receipt, order);
            }
        }
    }

    // --- Mapper methods ---

    private ReceiptDto mapToDto(ReceiptEntity entity, List<ReceiptItemEntity> items) {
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

        // Build hierarchy map
        List<ReceiptItemDto> mainItems = new ArrayList<>();
        java.util.Map<UUID, ReceiptItemDto> dtoMap = new java.util.HashMap<>();

        // First pass: create DTOs
        for (ReceiptItemEntity itemEntity : items) {
            ReceiptItemDto itemDto = mapItemToDto(itemEntity);
            dtoMap.put(itemDto.getId(), itemDto);
        }

        // Second pass: link standard
        for (ReceiptItemEntity itemEntity : items) {
            ReceiptItemDto itemDto = dtoMap.get(itemEntity.getId());
            if (itemEntity.getParentItem() == null) {
                mainItems.add(itemDto);
            } else {
                ReceiptItemDto parentDto = dtoMap.get(itemEntity.getParentItem().getId());
                if (parentDto != null) {
                    parentDto.addChild(itemDto);
                    itemDto.setParentId(parentDto.getId());
                } else {
                    mainItems.add(itemDto); // fallback
                }
            }
        }

        dto.setItems(mainItems);
        return dto;
    }

    private ReceiptItemDto mapItemToDto(ReceiptItemEntity entity) {
        ReceiptItemDto dto = new ReceiptItemDto();
        dto.setId(entity.getId());
        if (entity.getParentItem() != null) {
            dto.setParentId(entity.getParentItem().getId());
        }
        dto.setKind(entity.getKind());
        dto.setAdjustmentType(entity.getAdjustmentType());
        dto.setName(entity.getName());
        dto.setQuantity(entity.getQuantity());
        dto.setUnitPrice(entity.getUnitPrice());
        dto.setPrice(entity.getPrice());
        dto.setAmount(entity.getAmount());
        dto.setSortOrder(entity.getSortOrder());
        return dto;
    }
}
