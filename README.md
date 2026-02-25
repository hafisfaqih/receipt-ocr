# Receipt OCR – Google Document AI Expense Parser

A Spring Boot REST API that processes receipt images/PDFs through the Google Document AI **Expense Parser** processor and returns structured JSON.

## Prerequisites

| Tool | Version |
|------|---------|
| Java | 21+ |
| Maven | 3.9+ |
| Google Cloud SDK (`gcloud`) | latest |

## Authentication (Application Default Credentials)

No service account key file is required. Authenticate locally with your Google account:

```bash
# 1. Log in to your Google account
gcloud auth login

# 2. Set the active project
gcloud config set project <YOUR_PROJECT_ID>

# 3. Generate Application Default Credentials (ADC)
gcloud auth application-default login
```

The library will automatically pick up the ADC from `~/.config/gcloud/application_default_credentials.json`.

## Environment Variables

Before running, export the following environment variables:

```bash
export GCP_PROJECT_ID=your-gcp-project-id
export GCP_LOCATION=us                      # or "eu", depending on your processor region
export GCP_PROCESSOR_ID=your-processor-id  # found in the Document AI console
```

> **Finding your Processor ID:**  
> Google Cloud Console → Document AI → My Processors → click the Expense Parser → copy the ID from the URL or detail page.

## Running Locally

```bash
# 1. (Optional) Set env vars inline
export GCP_PROJECT_ID=my-project
export GCP_LOCATION=us
export GCP_PROCESSOR_ID=abc123456789

# 2. Run with Maven
mvn spring-boot:run
```

The server starts on **http://localhost:8080**.

## Building a Fat JAR

```bash
mvn clean package -DskipTests
java -jar target/receipt-ocr-1.0.0-SNAPSHOT.jar
```

## API Reference

### Health Check

```http
GET /health
```

**Response 200:**
```json
{"status": "ok"}
```

---

### Process Receipt

```http
POST /api/ocr/receipt
Content-Type: multipart/form-data
```

**Field:** `file` – receipt file (`image/jpeg`, `image/png`, or `application/pdf`), max 10 MB.

**Response 200:**
```json
{
  "merchantName": "Supermart",
  "date": "2024-11-15",
  "subtotal": 45.60,
  "tax": 4.56,
  "total": 50.16,
  "currency": "USD",
  "items": [
    {
      "description": "Organic Milk 1L",
      "quantity": 2.0,
      "unitPrice": 3.99,
      "price": 7.98
    }
  ]
}
```

Fields are `null` when the processor did not detect a value.

**Error Responses:**

| Status | `error` | Reason |
|--------|---------|--------|
| 400 | `INVALID_FILE` | No file attached or file is empty |
| 413 | `FILE_TOO_LARGE` | File exceeds 10 MB |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Only jpg/png/pdf are accepted |
| 502 | `OCR_PROVIDER_ERROR` | Document AI returned an error |
| 500 | `INTERNAL_ERROR` | Unexpected server error |

### Example cURL Commands

```bash
# JPEG receipt
curl -F "file=@receipt.jpg" http://localhost:8080/api/ocr/receipt

# PNG receipt
curl -F "file=@receipt.png" http://localhost:8080/api/ocr/receipt

# PDF invoice
curl -F "file=@invoice.pdf" http://localhost:8080/api/ocr/receipt

# Pretty-print JSON with jq
curl -sF "file=@receipt.jpg" http://localhost:8080/api/ocr/receipt | jq .
```

## Project Structure

```
src/main/java/com/example/receiptocr/
├── ReceiptOcrApplication.java           # Spring Boot entry point
├── controller/
│   └── OcrController.java               # GET /health, POST /api/ocr/receipt
├── dto/
│   ├── ReceiptResult.java               # Top-level response DTO
│   └── ReceiptItem.java                 # Line-item DTO
├── service/
│   ├── ReceiptOcrService.java           # Interface
│   └── GcpDocumentAiExpenseOcrService.java  # Document AI implementation
└── exception/
    ├── OcrProviderException.java        # Marker exception for GCP errors
    └── GlobalExceptionHandler.java      # @RestControllerAdvice error handler

src/main/resources/
└── application.yml                      # Server & multipart configuration
```

## Known Entity Types (Expense Parser)

The service includes fallback aliases for the following entity types returned by the Document AI Expense Parser. If your processor version uses different names, extend the `*_TYPES` sets in `GcpDocumentAiExpenseOcrService`.

| Field | Recognized entity types |
|-------|------------------------|
| merchantName | `supplier_name`, `merchant_name`, `vendor_name` |
| date | `purchase_date`, `invoice_date`, `date` |
| total | `total_amount`, `total`, `grand_total`, `amount_due` |
| subtotal | `subtotal`, `net_amount` |
| tax | `tax`, `vat`, `tax_amount`, `total_tax_amount` |
| currency | `currency`, `currency_code` (or from money normalized value) |
| items | `line_item` with nested properties |

Enable `DEBUG` logging (`logging.level.com.example.receiptocr=DEBUG` in `application.yml`) to see all entity types returned by the processor for a given document.

## License

MIT
