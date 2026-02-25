package com.example.receiptocr.service;

import com.example.receiptocr.dto.ReceiptItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GcpDocumentAiExpenseOcrServiceTest {

    private GcpDocumentAiExpenseOcrService service;
    private Method assembleMethod;

    @BeforeEach
    void setUp() throws Exception {
        service = new GcpDocumentAiExpenseOcrService("dummy-project", "us", "dummy-processor", false);

        // We test the private assembler method via reflection as it holds the core
        // logic
        assembleMethod = GcpDocumentAiExpenseOcrService.class.getDeclaredMethod("assembleHierarchicalItems",
                List.class, java.util.Map.class, long.class, com.example.receiptocr.dto.ReceiptResult.class);
        assembleMethod.setAccessible(true);
    }

    @Test
    void testAssembleHierarchicalItems_MergeDescOnlyAndAmountOnly() throws Exception {
        ReceiptItem item1 = new ReceiptItem();
        item1.setDescription("Nasi Goreng");
        item1.setQuantity(1.0);

        ReceiptItem item2 = new ReceiptItem();
        item2.setPrice(25000.0);

        List<ReceiptItem> input = Arrays.asList(item1, item2);

        @SuppressWarnings("unchecked")
        List<ReceiptItem> result = (List<ReceiptItem>) assembleMethod.invoke(service, input,
                new java.util.IdentityHashMap<>(), Long.MAX_VALUE, new com.example.receiptocr.dto.ReceiptResult());

        assertEquals(1, result.size());
        assertEquals("Nasi Goreng", result.get(0).getDescription());
        assertEquals(25000.0, result.get(0).getPrice());
        assertEquals(1.0, result.get(0).getQuantity());
        assertEquals("MAIN", result.get(0).getKind());
    }

    @Test
    void testAssembleHierarchicalItems_AttachDiscountToParent() throws Exception {
        ReceiptItem main = new ReceiptItem();
        main.setDescription("NAKAJIMA SUISAN");
        main.setPrice(30000.0);

        ReceiptItem discount = new ReceiptItem();
        discount.setDescription("Aeon card disc");
        discount.setPrice(-600.0);

        List<ReceiptItem> input = Arrays.asList(main, discount);

        @SuppressWarnings("unchecked")
        List<ReceiptItem> result = (List<ReceiptItem>) assembleMethod.invoke(service, input,
                new java.util.IdentityHashMap<>(), Long.MAX_VALUE, new com.example.receiptocr.dto.ReceiptResult());

        assertEquals(1, result.size());
        assertEquals("NAKAJIMA SUISAN", result.get(0).getDescription());

        // Check children
        List<ReceiptItem> children = result.get(0).getChildren();
        assertNotNull(children);
        assertEquals(1, children.size());

        ReceiptItem child = children.get(0);
        assertEquals("Aeon card disc", child.getDescription());
        assertEquals("ADJUSTMENT", child.getKind());
        assertEquals("DISCOUNT", child.getAdjustmentType());
        // Verify discount conversion to negative equivalent
        assertEquals(-600.0, child.getAmount());

        // Legacy discount total is maintained on parent
        assertEquals(600.0, result.get(0).getDiscount());
    }

    @Test
    void testAssembleHierarchicalItems_AttachAddonToParent() throws Exception {
        ReceiptItem main = new ReceiptItem();
        main.setDescription("Kopi Susu");
        main.setPrice(15000.0);

        ReceiptItem addon = new ReceiptItem();
        addon.setDescription("Extra Gula");
        addon.setPrice(2000.0);

        List<ReceiptItem> input = Arrays.asList(main, addon);

        @SuppressWarnings("unchecked")
        List<ReceiptItem> result = (List<ReceiptItem>) assembleMethod.invoke(service, input,
                new java.util.IdentityHashMap<>(), Long.MAX_VALUE, new com.example.receiptocr.dto.ReceiptResult());

        assertEquals(1, result.size());

        List<ReceiptItem> children = result.get(0).getChildren();
        assertEquals(1, children.size());

        ReceiptItem child = children.get(0);
        assertEquals("Extra Gula", child.getDescription());
        assertEquals("ADJUSTMENT", child.getKind());
        assertEquals("ADDON", child.getAdjustmentType());
        assertEquals(2000.0, child.getAmount());
    }

    @Test
    void testAssembleHierarchicalItems_MergeMultipleDescOnlyAndAmountOnly() throws Exception {
        ReceiptItem item1 = new ReceiptItem();
        item1.setDescription("HONDA SS SEAL");

        ReceiptItem item2 = new ReceiptItem();
        item2.setDescription("BAGIAN DEPAN");

        ReceiptItem item3 = new ReceiptItem();
        item3.setPrice(40000.0);
        item3.setQuantity(1.0);

        List<ReceiptItem> input = Arrays.asList(item1, item2, item3);

        @SuppressWarnings("unchecked")
        List<ReceiptItem> result = (List<ReceiptItem>) assembleMethod.invoke(service, input,
                new java.util.IdentityHashMap<>(), Long.MAX_VALUE, new com.example.receiptocr.dto.ReceiptResult());

        assertEquals(1, result.size());
        assertEquals("HONDA SS SEAL BAGIAN DEPAN", result.get(0).getDescription());
        assertEquals(40000.0, result.get(0).getPrice());
        assertEquals(1.0, result.get(0).getQuantity());
        assertEquals("MAIN", result.get(0).getKind());
    }

    @Test
    void testIsBarcodeLike() throws Exception {
        Method isBarcodeLikeMethod = GcpDocumentAiExpenseOcrService.class.getDeclaredMethod("isBarcodeLike",
                String.class);
        isBarcodeLikeMethod.setAccessible(true);

        assertTrue((Boolean) isBarcodeLikeMethod.invoke(service, "000000209946"));
        assertTrue((Boolean) isBarcodeLikeMethod.invoke(service, "123456"));
        assertFalse((Boolean) isBarcodeLikeMethod.invoke(service, "12345"));
        assertFalse((Boolean) isBarcodeLikeMethod.invoke(service, "NAKAJIMA 123"));
    }

    @Test
    void testMapLineItemEntity_BarcodeReplacement() throws Exception {
        Method mapLineItemMethod = GcpDocumentAiExpenseOcrService.class.getDeclaredMethod("mapLineItemEntity",
                com.google.cloud.documentai.v1.Document.Entity.class, String.class);
        mapLineItemMethod.setAccessible(true);

        String docText = "NPWP: 12.345.678.9-012.000\nKasir: Administrator\n001 NAKAJIMA SUISAN\n000000209946 6,000  2  12,000\nAeon card disc -600";
        int startIndex = docText.indexOf("000000209946");
        int endIndex = startIndex + 12;

        com.google.cloud.documentai.v1.Document.Entity lineItemEntity = com.google.cloud.documentai.v1.Document.Entity
                .newBuilder()
                .setType("line_item")
                .setTextAnchor(com.google.cloud.documentai.v1.Document.TextAnchor.newBuilder()
                        .addTextSegments(com.google.cloud.documentai.v1.Document.TextAnchor.TextSegment.newBuilder()
                                .setStartIndex(startIndex)
                                .setEndIndex(endIndex)
                                .build())
                        .build())
                .addProperties(com.google.cloud.documentai.v1.Document.Entity.newBuilder()
                        .setType("line_item/description")
                        .setMentionText("000000209946")
                        .build())
                .addProperties(com.google.cloud.documentai.v1.Document.Entity.newBuilder()
                        .setType("line_item/amount")
                        .setMentionText("12,000")
                        .build())
                .build();

        ReceiptItem item = (ReceiptItem) mapLineItemMethod.invoke(service, lineItemEntity, docText);

        assertEquals("NAKAJIMA SUISAN", item.getDescription());
        assertEquals(12000.0, item.getPrice());
    }

    @Test
    void testMapLineItemEntity_BarcodeReplacement_ForwardFallback() throws Exception {
        Method mapLineItemMethod = GcpDocumentAiExpenseOcrService.class.getDeclaredMethod("mapLineItemEntity",
                com.google.cloud.documentai.v1.Document.Entity.class, String.class);
        mapLineItemMethod.setAccessible(true);

        // The name comes AFTER the barcode here
        String docText = "Email: abc@aeon.co.id\n000000209946 6,000  2  12,000\n001 NAKAJIMA SUISAN\nAeon card disc -600";
        int startIndex = docText.indexOf("000000209946");
        int endIndex = startIndex + 12;

        com.google.cloud.documentai.v1.Document.Entity lineItemEntity = com.google.cloud.documentai.v1.Document.Entity
                .newBuilder()
                .setType("line_item")
                .setTextAnchor(com.google.cloud.documentai.v1.Document.TextAnchor.newBuilder()
                        .addTextSegments(com.google.cloud.documentai.v1.Document.TextAnchor.TextSegment.newBuilder()
                                .setStartIndex(startIndex)
                                .setEndIndex(endIndex)
                                .build())
                        .build())
                .addProperties(com.google.cloud.documentai.v1.Document.Entity.newBuilder()
                        .setType("line_item/description")
                        .setMentionText("000000209946")
                        .build())
                .addProperties(com.google.cloud.documentai.v1.Document.Entity.newBuilder()
                        .setType("line_item/amount")
                        .setMentionText("12,000")
                        .build())
                .build();

        ReceiptItem item = (ReceiptItem) mapLineItemMethod.invoke(service, lineItemEntity, docText);

        assertEquals("NAKAJIMA SUISAN", item.getDescription());
        assertEquals(12000.0, item.getPrice());
    }
}
