package com.example.receiptocr.repository;

import com.example.receiptocr.entity.ReceiptItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ReceiptItemRepository extends JpaRepository<ReceiptItemEntity, UUID> {

    List<ReceiptItemEntity> findByReceiptIdOrderBySortOrderAsc(UUID receiptId);

    void deleteByReceiptId(UUID receiptId);
}
