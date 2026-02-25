package com.example.receiptocr.service;

import com.example.receiptocr.exception.ConfigException;
import com.example.receiptocr.dto.ReceiptItem;
import com.example.receiptocr.dto.ReceiptResult;
import com.google.cloud.documentai.v1.Document;
import com.google.cloud.documentai.v1.DocumentProcessorServiceClient;
import com.google.cloud.documentai.v1.DocumentProcessorServiceSettings;
import com.google.cloud.documentai.v1.ProcessRequest;
import com.google.cloud.documentai.v1.ProcessResponse;
import com.google.cloud.documentai.v1.RawDocument;
import com.google.protobuf.ByteString;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class GcpDocumentAiExpenseOcrService implements ReceiptOcrService {

    private static final Logger log = LoggerFactory.getLogger(GcpDocumentAiExpenseOcrService.class);

    // Entity type aliases ─ Document AI may use different names depending on
    // processor version / region. We keep fallback sets for robustness.
    private static final Set<String> MERCHANT_TYPES = Set.of(
            "supplier_name", "merchant_name", "vendor_name", "supplier", "merchant");
    private static final Set<String> DATE_TYPES = Set.of(
            "purchase_date", "invoice_date", "date", "receipt_date", "transaction_date",
            "end_date");
    private static final Set<String> TOTAL_TYPES = Set.of(
            "total_amount", "total", "grand_total", "amount_due", "amount_paid", "total_payment");
    private static final Set<String> SUBTOTAL_TYPES = Set.of(
            "subtotal", "net_amount", "subtotal_amount");
    private static final Set<String> TAX_TYPES = Set.of(
            "tax", "vat", "tax_amount", "total_tax_amount", "gst", "hst", "ppn");
    private static final Set<String> SERVICE_TYPES = Set.of(
            "service", "service_charge", "tip");
    private static final Set<String> DISCOUNT_TYPES = Set.of(
            "discount", "total_discount", "promo");
    private static final Set<String> CURRENCY_TYPES = Set.of(
            "currency", "currency_code");
    private static final Set<String> LINE_ITEM_TYPES = Set.of(
            "line_item", "item", "line-item", "receipt_item");
    private static final Set<String> OTHER_FEES_TYPES = Set.of(
            "other_fees", "fees");

    // Nested property type aliases inside a line_item entity
    private static final Set<String> ITEM_DESC_TYPES = Set.of(
            "line_item/description", "description", "item_description",
            "line_item/product_code", "product_code", "name");
    private static final Set<String> ITEM_QTY_TYPES = Set.of(
            "line_item/quantity", "quantity", "qty");
    private static final Set<String> ITEM_UNIT_PRICE_TYPES = Set.of(
            "line_item/unit_price", "unit_price", "price_per_unit");
    private static final Set<String> ITEM_AMOUNT_TYPES = Set.of(
            "line_item/amount", "amount", "line_item/total_amount", "price",
            "line_item/price", "subtotal");

    private final String projectId;
    private final String location;
    private final String processorId;
    private final boolean sensitiveLogging;

    public GcpDocumentAiExpenseOcrService(
            @Value("${GCP_PROJECT_ID:}") String projectId,
            @Value("${GCP_LOCATION:}") String location,
            @Value("${GCP_PROCESSOR_ID:}") String processorId,
            @Value("${app.logging.sensitive:false}") boolean sensitiveLogging) {

        this.projectId = projectId;
        this.location = location;
        this.processorId = processorId;
        this.sensitiveLogging = sensitiveLogging;

        if (projectId == null || projectId.isBlank() || projectId.contains("dummy-project-id")) {
            throw new ConfigException("Missing or invalid GCP_PROJECT_ID environment variable.");
        }
        if (location == null || location.isBlank()) {
            throw new ConfigException("Missing or invalid GCP_LOCATION environment variable.");
        }
        if (processorId == null || processorId.isBlank() || processorId.contains("dummy-processor-id")) {
            throw new ConfigException("Missing or invalid GCP_PROCESSOR_ID environment variable.");
        }

        log.info("GcpDocumentAiExpenseOcrService initialized: project={}, location={}, processor={}",
                projectId, location, processorId);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    @Override
    public ReceiptResult parse(MultipartFile file) throws Exception {
        String mimeType = resolveMimeType(file);
        byte[] rawBytes = file.getBytes();

        // Build regional endpoint: e.g. "us-documentai.googleapis.com:443"
        String endpoint = location + "-documentai.googleapis.com:443";

        DocumentProcessorServiceSettings settings = DocumentProcessorServiceSettings
                .newBuilder()
                .setEndpoint(endpoint)
                .build();

        try (DocumentProcessorServiceClient client = DocumentProcessorServiceClient.create(settings)) {
            String processorName = "projects/" + projectId + "/locations/" + location + "/processors/" + processorId;

            RawDocument rawDocument = RawDocument.newBuilder()
                    .setContent(ByteString.copyFrom(rawBytes))
                    .setMimeType(mimeType)
                    .build();

            ProcessRequest request = ProcessRequest.newBuilder()
                    .setName(processorName)
                    .setRawDocument(rawDocument)
                    .build();

            log.debug("Sending document to Document AI: processor={}, mimeType={}, bytes={}",
                    processorName, mimeType, rawBytes.length);

            ProcessResponse response = client.processDocument(request);
            Document document = response.getDocument();

            // Dump raw document to JSON for local testing
            try (java.io.PrintWriter out = new java.io.PrintWriter("raw-gcp-document.json")) {
                out.println(com.google.protobuf.util.JsonFormat.printer().print(document));
            } catch (Exception e) {
                log.error("Failed to dump raw document JSON", e);
            }

            return mapDocumentToReceiptResult(document);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Mapping
    // ─────────────────────────────────────────────────────────────────────────

    private ReceiptResult mapDocumentToReceiptResult(Document document) {
        ReceiptResult result = new ReceiptResult();
        List<ReceiptItem> rawItems = new ArrayList<>();
        // Map item → its source entity so later passes can use text anchor positions
        Map<ReceiptItem, Document.Entity> itemEntityMap = new IdentityHashMap<>();
        String docText = document.getText();
        List<Document.Entity> lineItemEntities = new ArrayList<>();

        if (sensitiveLogging) {
            log.info("=== Document AI processing started. Entities: {} ===", document.getEntitiesCount());
            logEntityTypesSensitive(document);
        } else {
            log.debug("Found {} entities in document", document.getEntitiesCount());
            logEntityTypesDebug(document);
        }

        long footerStartIndex = Long.MAX_VALUE;

        // Pass 1: find totals and structural boundaries
        for (Document.Entity entity : document.getEntitiesList()) {
            String type = entity.getType().toLowerCase().replace("-", "_");
            String text = entity.getMentionText();

            if (MERCHANT_TYPES.contains(type)) {
                result.setMerchantName(text);
            } else if (DATE_TYPES.contains(type)) {
                result.setDate(extractDate(entity));
            } else if (TOTAL_TYPES.contains(type)) {
                result.setTotal(extractMoney(entity));
                if (entity.hasTextAnchor() && entity.getTextAnchor().getTextSegmentsCount() > 0) {
                    long pos = entity.getTextAnchor().getTextSegments(0).getStartIndex();
                    if (pos < footerStartIndex)
                        footerStartIndex = pos;
                }
            } else if (SUBTOTAL_TYPES.contains(type)) {
                result.setSubtotal(extractMoney(entity));
            } else if (TAX_TYPES.contains(type)) {
                result.setTax(extractMoney(entity));
            } else if (SERVICE_TYPES.contains(type)) {
                result.setService(extractMoney(entity));
            } else if (DISCOUNT_TYPES.contains(type)) {
                result.setDiscountTotal(extractMoney(entity));
            } else if (OTHER_FEES_TYPES.contains(type)) {
                result.setOtherFees(extractMoney(entity));
            } else if (CURRENCY_TYPES.contains(type)) {
                // Prefer normalized ISO currency code over raw mention text (which may be a
                // symbol like "Rp")
                String currencyCode = extractCurrencyCode(entity);
                result.setCurrency(currencyCode);
            } else if (LINE_ITEM_TYPES.contains(type)) {
                lineItemEntities.add(entity);
            }
        }

        // Enhance footerStart lookup using text keywords commonly found in Indonesian
        // receipts
        if (docText != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)\\n\\s*(total paid|total payment|total\\s*:)").matcher(docText);
            if (m.find()) {
                if (m.start() < footerStartIndex) {
                    footerStartIndex = m.start();
                }
            }
        }

        // Fallback: extract currency from any money normalized value
        if (result.getCurrency() == null) {
            result.setCurrency(extractCurrencyFromEntities(document));
        }
        if (result.getCurrency() == null && docText != null) {
            if (docText.contains("Rp") || docText.contains("IDR"))
                result.setCurrency("IDR");
            else if (docText.contains("$"))
                result.setCurrency("USD");
            else if (docText.contains("€"))
                result.setCurrency("EUR");
            else if (docText.contains("£"))
                result.setCurrency("GBP");
        }

        // Fallback total calculation
        if (result.getTotal() == null && result.getSubtotal() != null) {
            result.setTotal(result.getSubtotal());
        }

        // Sort items by text anchor
        lineItemEntities.sort(Comparator.comparingInt(e -> {
            if (e.hasTextAnchor() && e.getTextAnchor().getTextSegmentsCount() > 0) {
                return (int) e.getTextAnchor().getTextSegments(0).getStartIndex();
            }
            return Integer.MAX_VALUE;
        }));

        for (Document.Entity entity : lineItemEntities) {
            if (log.isDebugEnabled()) {
                long startInfo = 0, endInfo = 0;
                if (entity.hasTextAnchor() && entity.getTextAnchor().getTextSegmentsCount() > 0) {
                    var seg = entity.getTextAnchor().getTextSegments(0);
                    startInfo = seg.getStartIndex();
                    endInfo = seg.getEndIndex();
                }
                log.debug("Mapping line_item entity at anchor [{}, {}]", startInfo, endInfo);
            }
            ReceiptItem item = mapLineItemEntity(entity, docText);
            // Ignore noise entities that only have a quantity (e.g. just "1") with no
            // description or price
            boolean isNoise = item.getDescription() == null && item.getPrice() == null && item.getUnitPrice() == null
                    && item.getQuantity() != null;
            if (!isNoise) {
                rawItems.add(item);
                itemEntityMap.put(item, entity);
            }
        }

        // Run the assembler to merge description-quantity-amount sequences
        // and attach adjustments hierarchically
        List<ReceiptItem> assembledItems = assembleHierarchicalItems(rawItems, itemEntityMap, footerStartIndex,
                result);

        result.setItems(assembledItems);
        log.debug("Mapped receipt – merchant={}, date={}, total={}, assembledItems={}",
                result.getMerchantName(), result.getDate(), result.getTotal(), assembledItems.size());

        return result;
    }

    /**
     * Replaces previous merge step: state-machine based assembler that:
     * 1) Merges consecutive orphan pieces (desc+qty without price followed by
     * price)
     * 2) Identifies addons/discounts based on keywords and amount sign.
     * 3) Attaches those adjustments as children to the most recent MAIN item or
     * pushes to totals.
     */
    private List<ReceiptItem> assembleHierarchicalItems(
            List<ReceiptItem> items,
            Map<ReceiptItem, Document.Entity> entityMap,
            long footerStartIndex,
            ReceiptResult result) {

        List<ReceiptItem> mainItems = new ArrayList<>();
        ReceiptItem pendingMain = null;

        for (int i = 0; i < items.size(); i++) {
            ReceiptItem current = items.get(i);
            Document.Entity entity = entityMap.get(current);
            long itemStartIndex = 0;
            if (entity != null && entity.hasTextAnchor() && entity.getTextAnchor().getTextSegmentsCount() > 0) {
                itemStartIndex = entity.getTextAnchor().getTextSegments(0).getStartIndex();
            }

            boolean hasDesc = current.getDescription() != null && !current.getDescription().isBlank();
            boolean hasAmt = current.getPrice() != null;

            if (!hasAmt && current.getUnitPrice() != null) {
                current.setPrice(current.getUnitPrice());
                hasAmt = true;
            }

            boolean isAfterFooter = itemStartIndex > 0 && itemStartIndex > footerStartIndex;
            if (isAfterFooter) {
                boolean hasMoney = false;
                if (current.getPrice() != null || current.getUnitPrice() != null)
                    hasMoney = true;
                if (hasDesc && current.getDescription().matches(".*\\d{3,}.*"))
                    hasMoney = true;

                if (!hasMoney) {
                    continue; // Skip noise after footer
                }
            }

            // Case A: Desc-only
            if (hasDesc && !hasAmt) {
                if (pendingMain == null) {
                    pendingMain = current;
                } else {
                    pendingMain.setDescription(pendingMain.getDescription() + " " + current.getDescription());
                    if (pendingMain.getQuantity() == null && current.getQuantity() != null) {
                        pendingMain.setQuantity(current.getQuantity());
                    }
                }
                continue;
            }

            // Case B: Amount-only
            if (!hasDesc && hasAmt) {
                if (pendingMain != null) {
                    pendingMain.setPrice(current.getPrice());
                    if (pendingMain.getQuantity() == null && current.getQuantity() != null) {
                        pendingMain.setQuantity(current.getQuantity());
                    }
                    if (pendingMain.getUnitPrice() == null && current.getUnitPrice() != null) {
                        pendingMain.setUnitPrice(current.getUnitPrice());
                    }
                    if (entityMap.get(pendingMain) != null) {
                        entityMap.put(pendingMain, entityMap.get(pendingMain)); // anchor logic
                    }
                    current = pendingMain;
                    pendingMain = null;
                    hasDesc = true;
                } else {
                    ReceiptItem lastCommitted = null;
                    for (int j = mainItems.size() - 1; j >= 0; j--) {
                        if ("MAIN".equals(mainItems.get(j).getKind()) || mainItems.get(j).getKind() == null) {
                            lastCommitted = mainItems.get(j);
                            break;
                        }
                    }
                    if (lastCommitted != null && lastCommitted.getPrice() == null) {
                        lastCommitted.setPrice(current.getPrice());
                        if (lastCommitted.getQuantity() == null && current.getQuantity() != null) {
                            lastCommitted.setQuantity(current.getQuantity());
                        }
                        if (lastCommitted.getUnitPrice() == null && current.getUnitPrice() != null) {
                            lastCommitted.setUnitPrice(current.getUnitPrice());
                        }
                        continue;
                    } else {
                        log.debug("Dropped orphan amount-only item: {}", current.getPrice());
                        continue;
                    }
                }
            }

            // Flush pendingMain if it exists before processing the current fully formed
            // item
            if (pendingMain != null) {
                if (pendingMain.getQuantity() != null && pendingMain.getUnitPrice() != null) {
                    pendingMain.setPrice(
                            Math.round(pendingMain.getQuantity() * pendingMain.getUnitPrice() * 1000.0) / 1000.0);
                    classifyAdjustment(pendingMain);
                    if (pendingMain.getKind() == null)
                        pendingMain.setKind("MAIN");
                    mainItems.add(pendingMain);
                } else {
                    log.debug("Dropped unmerged pending description: {}", pendingMain.getDescription());
                }
                pendingMain = null;
            }

            // Classification and Hierarchy Logic for `current`
            classifyAdjustment(current);

            // Hierarchical attachment
            if ("ADJUSTMENT".equals(current.getKind())) {
                if (isAfterFooter) {
                    // Push to totals if appeared after footer boundaries
                    String type = current.getAdjustmentType();
                    Double amt = current.getAmount();
                    if (amt != null) {
                        double absAmt = Math.abs(amt);
                        if ("DISCOUNT".equals(type)) {
                            result.setDiscountTotal(
                                    (result.getDiscountTotal() == null ? 0 : result.getDiscountTotal()) + absAmt);
                        } else if ("FEE".equals(type)) {
                            result.setService((result.getService() == null ? 0 : result.getService()) + absAmt);
                        } else {
                            result.setOtherFees((result.getOtherFees() == null ? 0 : result.getOtherFees()) + absAmt);
                        }
                    }
                    continue; // skip item attachment
                }

                if (!mainItems.isEmpty()) {
                    ReceiptItem parent = mainItems.get(mainItems.size() - 1);
                    parent.addChild(current);

                    // Legacy flattened discount calculation and net amount calculation
                    if ("DISCOUNT".equals(current.getAdjustmentType()) && current.getAmount() != null) {
                        double existing = parent.getDiscount() != null ? parent.getDiscount() : 0.0;
                        parent.setDiscount(Math.round((existing + Math.abs(current.getAmount())) * 1000.0) / 1000.0);
                    }

                    // Update parent's effective amount by adding the adjustment's amount (which is
                    // negative for discounts, positive for addons)
                    if (parent.getAmount() != null && current.getAmount() != null) {
                        parent.setAmount(Math.round((parent.getAmount() + current.getAmount()) * 1000.0) / 1000.0);
                    }
                } else {
                    // Orphan adjustment - append to root
                    mainItems.add(current);
                }
            } else {
                current.setKind("MAIN");
                mainItems.add(current);
            }
        }

        // Final flush
        if (pendingMain != null) {
            if (pendingMain.getQuantity() != null && pendingMain.getUnitPrice() != null) {
                pendingMain
                        .setPrice(Math.round(pendingMain.getQuantity() * pendingMain.getUnitPrice() * 1000.0) / 1000.0);
                classifyAdjustment(pendingMain);
                if (pendingMain.getKind() == null)
                    pendingMain.setKind("MAIN");
                mainItems.add(pendingMain);
            } else {
                log.debug("Dropped unmerged pending description at end: {}", pendingMain.getDescription());
            }
        }

        return mainItems;
    }

    private void classifyAdjustment(ReceiptItem item) {
        if (item.getPrice() == null)
            return;

        String desc = item.getDescription() != null ? item.getDescription().toLowerCase() : "";
        double val = item.getPrice();

        // Initialize amount to the exact base price for MAIN items initially
        item.setAmount(val);

        if (val < 0 || desc.matches(".*\\b(disc|diskon|discount|promo|voucher|coupon|cashback|hemat)\\b.*")) {
            item.setKind("ADJUSTMENT");
            item.setAdjustmentType("DISCOUNT");
            // Ensure amount is negative for consistency on discounts
            if (val > 0) {
                item.setAmount(-val);
                item.setPrice(-val); // Sync price to be negative too if it's explicitly a discount line
            }
        } else if (val > 0 && desc.matches(".*\\b(add|addon|add-on|extra|topping|sendok|packaging|plastik)\\b.*")) {
            item.setKind("ADJUSTMENT");
            item.setAdjustmentType("ADDON");
        } else if (desc.matches(".*\\b(service|servis|svc|tip|gratuity)\\b.*")) {
            item.setKind("ADJUSTMENT");
            item.setAdjustmentType("FEE");
        } else {
            item.setKind("MAIN");
        }
    }

    private boolean isBarcodeLike(String desc) {
        if (desc == null)
            return false;
        String digitsOnly = desc.replaceAll("\\D", "");
        return digitsOnly.length() >= 6 && (double) digitsOnly.length() / desc.length() > 0.8;
    }

    private boolean isDiscountLabel(String desc) {
        if (desc == null)
            return false;
        String lower = desc.toLowerCase();
        return lower.matches(".*\\b(disc|diskon|discount|promo|voucher|coupon|cashback|hemat)\\b.*");
    }

    private ReceiptItem mapLineItemEntity(Document.Entity lineItemEntity, String docText) {
        ReceiptItem item = new ReceiptItem();
        List<Double> quantityCandidates = new ArrayList<>();

        for (Document.Entity prop : lineItemEntity.getPropertiesList()) {
            String propType = prop.getType().toLowerCase();
            String propText = prop.getMentionText();

            if (ITEM_DESC_TYPES.contains(propType)) {
                // Prefer description over product_code; don't overwrite a real name with a code
                if (item.getDescription() == null || propType.contains("description")) {
                    item.setDescription(propText);
                }
            } else if (ITEM_QTY_TYPES.contains(propType)) {
                // Collect ALL quantity candidates — Document AI sometimes puts unit_price here
                Double val = extractNumber(prop);
                if (val != null)
                    quantityCandidates.add(val);
            } else if (ITEM_UNIT_PRICE_TYPES.contains(propType)) {
                item.setUnitPrice(extractMoney(prop));
            } else if (ITEM_AMOUNT_TYPES.contains(propType)) {
                item.setPrice(extractMoney(prop));
            }
        }

        // Resolve quantity candidates:
        // If there are 2+ values, the small integer is real quantity; the larger is
        // unit price
        if (quantityCandidates.size() == 1) {
            item.setQuantity(quantityCandidates.get(0));
        } else if (quantityCandidates.size() >= 2) {
            // Sort: smallest first
            quantityCandidates.sort(Double::compareTo);
            double smallVal = quantityCandidates.get(0);
            double largeVal = quantityCandidates.get(quantityCandidates.size() - 1);
            // Small value is quantity if it looks like an integer count (≤ 999)
            if (smallVal <= 999 && smallVal == Math.floor(smallVal)) {
                item.setQuantity(smallVal);
                if (item.getUnitPrice() == null) {
                    item.setUnitPrice(largeVal);
                }
            } else {
                // Ambiguous — take last (usually the real total count)
                item.setQuantity(quantityCandidates.get(quantityCandidates.size() - 1));
            }
        }

        // Fallback: compute unitPrice = price / quantity when not provided
        if (item.getUnitPrice() == null
                && item.getPrice() != null
                && item.getQuantity() != null
                && item.getQuantity() > 0) {
            double computed = item.getPrice() / item.getQuantity();
            // Round to 3 decimal places
            item.setUnitPrice(Math.round(computed * 1000.0) / 1000.0);
        }

        // For discount items only: try to recover the missing discount amount.
        // We deliberately restrict these fallbacks to discount-labeled descriptions to
        // avoid
        // misassigning amounts to regular product name-only entities (e.g. "002 UNAGI
        // INARI COM").
        if (item.getPrice() == null && isDiscountLabel(item.getDescription())) {
            // Fallback 1: negative number in the entity's own mentionText
            // e.g. mentionText = "Aeon card disc -600"
            Double fallback = extractNegativeFromText(lineItemEntity.getMentionText());
            if (fallback != null)
                item.setPrice(fallback);

            // Fallback 2: look at the raw document text immediately after this entity's
            // text anchor — the discount amount may be on the same or next line in OCR
            // text.
            if (item.getPrice() == null && docText != null) {
                Double textFallback = extractAmountAfterEntity(lineItemEntity, docText);
                if (textFallback != null)
                    item.setPrice(textFallback);
            }
        }

        // Fallback: lookup candidate product name if Description is purely a barcode
        if (isBarcodeLike(item.getDescription())) {
            item.setDescription(resolveBestDescription(lineItemEntity, item.getDescription(), docText));
        }

        return item;
    }

    /** Extract the first negative number found in a raw text string. */
    private Double extractNegativeFromText(String text) {
        if (text == null)
            return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("-[\\d][\\d.,]*")
                .matcher(text);
        if (m.find())
            return parseDouble(m.group());
        return null;
    }

    /**
     * Look at the raw document text in the ~150-char window AFTER an entity's text
     * anchor end
     * and return the first negative number found (e.g. discount amount that
     * Document AI
     * put in the entity properties as absent but it's visible in the OCR text).
     */
    private Double extractAmountAfterEntity(Document.Entity entity, String docText) {
        if (entity == null || docText == null || !entity.hasTextAnchor())
            return null;
        var segs = entity.getTextAnchor().getTextSegmentsList();
        if (segs.isEmpty())
            return null;
        int end = (int) segs.get(segs.size() - 1).getEndIndex();
        if (end >= docText.length())
            return null;
        int windowEnd = Math.min(docText.length(), end + 150);
        String window = docText.substring(end, windowEnd);
        // Take only the first line after the entity (avoid bleeding into unrelated
        // items)
        int newline = window.indexOf('\n');
        if (newline > 0)
            window = window.substring(0, newline + 1)
                    + (window.length() > newline + 1 ? window.substring(newline + 1,
                            Math.min(window.length(), newline + 60)) : "");
        return extractNegativeFromText(window);
    }

    /**
     * Resolves the best product description by scanning raw text backwards and
     * forwards from an entity's anchor.
     * Prevents barcode-only descriptions by finding the closest human-readable
     * product name.
     */
    private String resolveBestDescription(Document.Entity entity, String mappedDescription, String docText) {
        if (entity == null || docText == null || !entity.hasTextAnchor())
            return mappedDescription;
        var segs = entity.getTextAnchor().getTextSegmentsList();
        if (segs.isEmpty())
            return mappedDescription;
        int start = (int) segs.get(0).getStartIndex();
        int end = (int) segs.get(0).getEndIndex();
        if (start < 0 || end < start)
            return mappedDescription;

        // a) scan max 200 character window (backward)
        int windowStart = Math.max(0, start - 200);
        String backwardWindow = docText.substring(windowStart, start);
        log.debug("resolveBestDescription backward window ({}..{}) = [{}]", windowStart, start,
                backwardWindow.replace("\n", "↵"));
        String backwardCandidate = findCandidateInLines(backwardWindow.split("\n"), true);
        if (backwardCandidate != null) {
            log.debug("resolveBestDescription found backward candidate: {}", backwardCandidate);
            return backwardCandidate;
        }

        // b) scan max 200 character window (forward)
        int windowEnd = Math.min(docText.length(), end + 200);
        String forwardWindow = docText.substring(end, windowEnd);
        log.debug("resolveBestDescription forward window ({}..{}) = [{}]", end, windowEnd,
                forwardWindow.replace("\n", "↵"));
        String forwardCandidate = findCandidateInLines(forwardWindow.split("\n"), false);
        if (forwardCandidate != null) {
            log.debug("resolveBestDescription found forward candidate: {}", forwardCandidate);
            return forwardCandidate;
        }

        return mappedDescription;
    }

    private String findCandidateInLines(String[] lines, boolean reverse) {
        int linesScanned = 0;
        int maxLines = 4;

        int startIdx = reverse ? lines.length - 1 : 0;
        int step = reverse ? -1 : 1;

        for (int i = startIdx; i >= 0 && i < lines.length && linesScanned < maxLines; i += step) {
            String line = lines[i].trim();
            if (line.isEmpty())
                continue;
            linesScanned++;

            // Stop if we hit a separator
            if (line.length() >= 3 && line.replaceAll("[^A-Za-z0-9]", "").length() <= 1) {
                log.debug("findCandidateInLines stopped at separator: {}", line);
                break;
            }
            // Stop if we hit header/metadata patterns (label:value, email, URL)
            if (line.contains("@") || line.contains("://") || line.toLowerCase().contains("www.")
                    || line.matches("(?i)[\\w\\s]{2,30}:.*")) {
                log.debug("findCandidateInLines stopped at metadata/header: {}", line);
                break;
            }

            if (isBarcodeLike(line) || isDiscountLabel(line)) {
                continue;
            }

            // choose first line that contains letters, is not too long
            if (line.matches(".*[A-Za-z].*") && line.length() <= 100) {
                // Ignore general non-product patterns (phone numbers, dates)
                String digitsOnly = line.replaceAll("[^0-9]", "");
                if (digitsOnly.length() >= 7 && line.matches("[+()\\d\\s\\-/]{7,}"))
                    continue;
                if (line.matches(".*\\d{1,4}[/\\-]\\d{1,2}[/\\-]\\d{2,4}.*"))
                    continue;

                // remove "001 " prefix
                String candidate = line.replaceFirst("^\\d{1,3}\\s+", "").trim();
                return candidate.isEmpty() ? line : candidate;
            }
        }
        return null;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Value extractors
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Try to extract a monetary Double from an entity.
     * Priority: NormalizedValue.moneyValue -> NormalizedValue.floatValue -> parse
     * mentionText
     */
    private Double extractMoney(Document.Entity entity) {
        if (entity.hasNormalizedValue()) {
            Document.Entity.NormalizedValue nv = entity.getNormalizedValue();
            if (nv.hasMoneyValue()) {
                long units = nv.getMoneyValue().getUnits();
                int nanos = nv.getMoneyValue().getNanos();
                return units + nanos / 1_000_000_000.0;
            }
            if (nv.getFloatValue() != 0f) {
                return (double) nv.getFloatValue();
            }
        }
        return parseDouble(entity.getMentionText());
    }

    /**
     * Extract a pure number (e.g. quantity).
     * Priority: NormalizedValue.floatValue -> parse mentionText
     */
    private Double extractNumber(Document.Entity entity) {
        if (entity.hasNormalizedValue()) {
            Document.Entity.NormalizedValue nv = entity.getNormalizedValue();
            if (nv.getFloatValue() != 0f) {
                return (double) nv.getFloatValue();
            }
        }
        return parseDouble(entity.getMentionText());
    }

    /**
     * Extract date string.
     * Priority: NormalizedValue.dateValue (structured) -> mentionText (raw OCR
     * text)
     * Note: nv.getText() is intentionally skipped — it can contain garbage partial
     * strings.
     */
    private String extractDate(Document.Entity entity) {
        if (entity.hasNormalizedValue()) {
            Document.Entity.NormalizedValue nv = entity.getNormalizedValue();
            if (nv.hasDateValue()) {
                com.google.type.Date d = nv.getDateValue();
                if (d.getYear() > 0) {
                    return String.format("%04d-%02d-%02d", d.getYear(), d.getMonth(), d.getDay());
                }
            }
        }
        // Fall back to raw OCR text as-is
        String raw = entity.getMentionText();
        return (raw != null && !raw.isBlank()) ? raw.trim() : null;
    }

    /**
     * Extract ISO currency code from a currency entity.
     * Priority: moneyValue.currencyCode -> normalizedValue.text -> mentionText (if
     * looks like ISO code)
     */
    private String extractCurrencyCode(Document.Entity entity) {
        if (entity.hasNormalizedValue()) {
            Document.Entity.NormalizedValue nv = entity.getNormalizedValue();
            if (nv.hasMoneyValue()) {
                String code = nv.getMoneyValue().getCurrencyCode();
                if (code != null && !code.isBlank())
                    return code;
            }
            String nvText = nv.getText();
            if (nvText != null && nvText.matches("[A-Z]{3}"))
                return nvText;
        }
        String raw = entity.getMentionText();
        if (raw != null) {
            raw = raw.trim();
            // Accept only 3-letter ISO codes (e.g. "IDR", "USD") — reject symbols like
            // "Rp", "$"
            if (raw.matches("[A-Z]{3}"))
                return raw;
        }
        return null;
    }

    /**
     * Fallback: scan all entities for any moneyValue that carries a currencyCode.
     */
    private String extractCurrencyFromEntities(Document document) {
        for (Document.Entity entity : document.getEntitiesList()) {
            if (entity.hasNormalizedValue()
                    && entity.getNormalizedValue().hasMoneyValue()) {
                String code = entity.getNormalizedValue().getMoneyValue().getCurrencyCode();
                if (code != null && !code.isBlank()) {
                    return code;
                }
            }
            for (Document.Entity prop : entity.getPropertiesList()) {
                if (prop.hasNormalizedValue()
                        && prop.getNormalizedValue().hasMoneyValue()) {
                    String code = prop.getNormalizedValue().getMoneyValue().getCurrencyCode();
                    if (code != null && !code.isBlank()) {
                        return code;
                    }
                }
            }
        }
        return null;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    /** Log entity types + nested property types at DEBUG with mention text. */
    private void logEntityTypesDebug(Document document) {
        for (Document.Entity entity : document.getEntitiesList()) {
            log.debug("  TYPE=[{}] conf={} TEXT=[{}]", entity.getType(), entity.getConfidence(),
                    entity.getMentionText());
        }
        log.info("=== End entities ===");
    }

    /**
     * Log entity types at INFO for counts and keys only (excludes mentionText for
     * PII safety).
     */
    private void logEntityTypesSensitive(Document document) {
        for (Document.Entity entity : document.getEntitiesList()) {
            log.info("  TYPE=[{}] props={}", entity.getType(), entity.getPropertiesCount());
        }
        log.info("=== End entities ===");
    }

    /**
     * Parse a numeric string that may use locale-specific thousand/decimal
     * separators.
     *
     * Rules applied in order:
     * 1. Both '.' and ',' present → whichever comes LAST is the decimal separator.
     * 2. Only ',' present → if exactly 3 digits follow it, treat as thousands
     * (remove);
     * otherwise treat as decimal (replace with '.').
     * 3. Only '.' present, single → if exactly 3 digits follow it, treat as
     * thousands (remove);
     * otherwise leave as decimal.
     * 4. Multiple '.' with no ',' → all are thousands separators (e.g. "1.234.567"
     * → 1234567).
     *
     * Examples: "12,000"→12000 "1.750"→1750 "-3,250"→-3250 "1.5"→1.5
     * "1,234.56"→1234.56
     */
    private Double parseDouble(String raw) {
        if (raw == null || raw.isBlank())
            return null;
        try {
            String s = raw.replaceAll("[^0-9.,-]", "").trim();
            if (s.isEmpty() || s.equals("-"))
                return null;

            boolean hasDot = s.contains(".");
            boolean hasComma = s.contains(",");

            if (hasDot && hasComma) {
                // Both separators: the one appearing LAST is the decimal separator
                int lastDot = s.lastIndexOf('.');
                int lastComma = s.lastIndexOf(',');
                if (lastDot > lastComma) {
                    // "1,234.56" → dot=decimal, comma=thousands
                    s = s.replace(",", "");
                } else {
                    // "1.234,56" → comma=decimal, dot=thousands
                    s = s.replace(".", "").replace(",", ".");
                }
            } else if (hasComma) {
                // Only comma: exactly 3 trailing digits → thousands separator
                int digitsAfter = s.length() - s.lastIndexOf(',') - 1;
                if (digitsAfter == 3) {
                    s = s.replace(",", ""); // "12,000" → "12000"
                } else {
                    s = s.replace(",", "."); // "1,5" → "1.5"
                }
            } else if (hasDot) {
                long dotCount = s.chars().filter(c -> c == '.').count();
                if (dotCount > 1) {
                    // Multiple dots → all are thousands separators ("1.234.567" → "1234567")
                    s = s.replace(".", "");
                } else {
                    // Single dot: exactly 3 trailing digits → thousands separator
                    int digitsAfter = s.length() - s.lastIndexOf('.') - 1;
                    if (digitsAfter == 3) {
                        s = s.replace(".", ""); // "1.750" → "1750"
                    }
                    // else: normal decimal dot — leave as-is
                }
            }

            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            log.trace("Could not parse '{}' as number", raw);
            return null;
        }
    }

    private String resolveMimeType(MultipartFile file) {
        String ct = file.getContentType();
        if (ct != null) {
            return switch (ct.toLowerCase()) {
                case "image/jpeg", "image/jpg" -> "image/jpeg";
                case "image/png" -> "image/png";
                case "application/pdf" -> "application/pdf";
                default -> ct;
            };
        }
        // Fallback: guess from filename
        String name = (file.getOriginalFilename() != null)
                ? file.getOriginalFilename().toLowerCase()
                : "";
        if (name.endsWith(".pdf"))
            return "application/pdf";
        if (name.endsWith(".png"))
            return "image/png";
        return "image/jpeg";
    }
}
