package com.society.module.maintenance.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.society.exception.BusinessException;
import com.society.exception.PaymentPendingException;
import com.society.module.maintenance.entity.MaintenanceBill;
import com.society.module.maintenance.entity.MaintenanceLedger;
import com.society.module.maintenance.entity.MaintenancePayment;
import com.society.module.maintenance.repository.MaintenanceBillRepository;
import com.society.module.maintenance.repository.MaintenancePaymentRepository;
import com.society.module.member.dto.CreatePaymentOrderRequest;
import com.society.module.member.dto.PaymentOrderResponse;
import com.society.module.member.dto.VerifyPaymentRequest;
import com.society.module.owner.entity.Owner;
import com.society.module.owner.entity.Unit;
import com.society.module.owner.entity.UnitOwner;
import com.society.module.owner.repository.OwnerRepository;
import com.society.module.owner.repository.UnitOwnerRepository;
import com.society.module.settings.service.SocietySettingsService;
import com.society.common.OptimisticRetry;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.MessageDigest;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Month;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class CashfreeService {

    private final MaintenanceBillRepository billRepository;
    private final MaintenancePaymentRepository paymentRepository;
    private final SocietySettingsService settingsService;
    private final OwnerRepository ownerRepository;
    private final UnitOwnerRepository unitOwnerRepository;
    private final com.society.module.owner.repository.UnitRepository unitRepository;
    private final Environment environment;
    private final OptimisticRetry optimisticRetry;
    private final ReceiptNumberService receiptNumberService;
    private final MaintenanceLedgerService ledgerService;
    private final SuspenseService suspenseService;
    private final BillCarryForwardService carryForward;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Self-proxy so retry re-invokes @Transactional cores in a fresh transaction. */
    @Autowired
    @Lazy
    private CashfreeService self;

    @Value("${app.cashfree.app-id:}")
    private String cashfreeAppId;

    @Value("${app.cashfree.secret-key:}")
    private String cashfreeSecretKey;

    @Value("${app.cashfree.api-version:2023-08-01}")
    private String apiVersion;

    @Value("${app.cashfree.environment:sandbox}")
    private String cashfreeEnv;

    @Value("${app.cashfree.return-url:http://localhost:4200/maintenance/payment-status}")
    private String returnUrl;

    @Value("${app.cashfree.notify-url:http://localhost:8080/api/maintenance/payments/webhook}")
    private String notifyUrl;

    @Value("${app.base-url:http://localhost:8080/api}")
    private String baseUrl;

    private String getBaseApiUrl() {
        if ("sandbox".equalsIgnoreCase(cashfreeEnv)) {
            return "https://sandbox.cashfree.com/pg";
        }
        return "https://api.cashfree.com/pg";
    }

    /**
     * True when the application is running under the "prod" Spring profile.
     * Mock/fallback behaviour (fake payment links, fake "PAID" statuses) is only
     * permitted outside prod so a misconfigured production deployment can never
     * fabricate a successful payment.
     */
    private boolean isProdProfile() {
        for (String profile : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    public Map<String, Object> createPaymentLink(MaintenanceBill bill) {
        if (cashfreeAppId == null || cashfreeAppId.isBlank()) {
            if (isProdProfile()) {
                throw new BusinessException("Cashfree payment gateway is not configured. Contact society admin.");
            }
            log.warn("Cashfree is not configured. Generating mock payment link for bill: {}", bill.getBillId());
            return createMockPaymentLink(bill);
        }

        try {
            RestTemplate restTemplate = new RestTemplate();
            String url = getBaseApiUrl() + "/orders";

            HttpHeaders headers = new HttpHeaders();
            headers.set("x-client-id", cashfreeAppId);
            headers.set("x-client-secret", cashfreeSecretKey);
            headers.set("x-api-version", apiVersion);
            headers.setContentType(MediaType.APPLICATION_JSON);

            String orderId = "MAINT-" + bill.getBillId() + "-" + System.currentTimeMillis();

            String customerName = bill.getUnit().getOwnerNames() != null
                    ? bill.getUnit().getOwnerNames() : "Owner";

            Map<String, Object> customerDetails = new LinkedHashMap<>();
            customerDetails.put("customer_id", "UNIT-" + bill.getUnit().getUnitId());
            customerDetails.put("customer_name", customerName);
            customerDetails.put("customer_phone", "9999999999");

            Map<String, Object> orderMeta = new LinkedHashMap<>();
            orderMeta.put("return_url", returnUrl + "?order_id={order_id}");
            orderMeta.put("notify_url", notifyUrl);

            String orderNote = "Maintenance for " + bill.getUnit().getUnitNumber()
                    + " - " + Month.of(bill.getBillMonth()) + " " + bill.getBillYear();

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("order_id", orderId);
            requestBody.put("order_amount", bill.getBalanceAmount().doubleValue());
            requestBody.put("order_currency", "INR");
            requestBody.put("customer_details", customerDetails);
            requestBody.put("order_meta", orderMeta);
            requestBody.put("order_note", orderNote);

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.POST, entity, Map.class);

            if (response.getStatusCode() == HttpStatus.OK || response.getStatusCode() == HttpStatus.CREATED) {
                Map<String, Object> responseBody = response.getBody();

                String cashfreeOrderId = (String) responseBody.get("order_id");
                String paymentSessionId = (String) responseBody.get("payment_session_id");
                String paymentLink = (String) responseBody.get("payment_link");

                bill.setCashfreeOrderId(cashfreeOrderId);
                bill.setPaymentLink(paymentLink);
                billRepository.save(bill);

                String qrCode = generateQrCode(paymentLink);

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("orderId", cashfreeOrderId);
                result.put("paymentLink", paymentLink);
                result.put("paymentSessionId", paymentSessionId);
                result.put("qrCode", qrCode);

                log.info("Payment link created successfully for bill: {}, orderId: {}", bill.getBillId(), cashfreeOrderId);
                return result;
            } else {
                log.error("Cashfree API returned non-success status: {}", response.getStatusCode());
                if (isProdProfile()) {
                    throw new BusinessException("Failed to generate payment link. Please try again.");
                }
                return createMockPaymentLink(bill);
            }

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error creating Cashfree payment link for bill: {}. Error: {}", bill.getBillId(), e.getMessage(), e);
            if (isProdProfile()) {
                throw new BusinessException("Failed to generate payment link. Please try again.");
            }
            return createMockPaymentLink(bill);
        }
    }

    private Map<String, Object> createMockPaymentLink(MaintenanceBill bill) {
        String mockOrderId = "MAINT-" + bill.getBillId() + "-" + System.currentTimeMillis();
        String mockPaymentLink = "http://localhost:4200/maintenance/bill/" + bill.getBillId();

        bill.setCashfreeOrderId(mockOrderId);
        bill.setPaymentLink(mockPaymentLink);
        billRepository.save(bill);

        String qrCode = generateQrCode(mockPaymentLink);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderId", mockOrderId);
        result.put("paymentLink", mockPaymentLink);
        result.put("paymentSessionId", "mock-session-" + bill.getBillId());
        result.put("qrCode", qrCode);

        return result;
    }

    public String generateQrCode(String paymentUrl) {
        try {
            QRCodeWriter qrCodeWriter = new QRCodeWriter();
            BitMatrix bitMatrix = qrCodeWriter.encode(paymentUrl, BarcodeFormat.QR_CODE, 300, 300);

            BufferedImage bufferedImage = MatrixToImageWriter.toBufferedImage(bitMatrix);

            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            ImageIO.write(bufferedImage, "PNG", outputStream);

            String base64Image = Base64.getEncoder().encodeToString(outputStream.toByteArray());
            return "data:image/png;base64," + base64Image;

        } catch (WriterException | IOException e) {
            log.error("Error generating QR code for URL: {}. Error: {}", paymentUrl, e.getMessage(), e);
            return null;
        }
    }

    /**
     * Handle a Cashfree payment webhook.
     *
     * @param rawBody   the exact raw JSON body Cashfree POSTed (needed for signature check)
     * @param signature the value of the x-webhook-signature header
     * @param timestamp the value of the x-webhook-timestamp header
     * @return true if the webhook was authenticated and processed (or safely ignored as a
     *         duplicate/non-success); false if the signature is invalid and the caller
     *         should respond with 401 so the sender is not told it succeeded.
     */
    @SuppressWarnings("unchecked")
    public boolean handlePaymentWebhook(String rawBody, String signature, String timestamp) {
        // ---- 1. Authenticate the payload BEFORE trusting anything in it ----
        if (!isWebhookSignatureValid(rawBody, signature, timestamp)) {
            log.warn("Rejected Cashfree webhook: invalid or missing signature");
            return false;
        }

        try {
            Map<String, Object> webhookData =
                    objectMapper.readValue(rawBody, Map.class);

            Map<String, Object> data = (Map<String, Object>) webhookData.get("data");
            if (data == null) {
                log.warn("Webhook data is null or missing 'data' field");
                return true; // authenticated but nothing to do
            }

            Map<String, Object> orderData = (Map<String, Object>) data.get("order");
            Map<String, Object> paymentData = (Map<String, Object>) data.get("payment");

            if (orderData == null || paymentData == null) {
                log.warn("Webhook missing order or payment data");
                return true;
            }

            String orderId = (String) orderData.get("order_id");
            String paymentStatus = (String) paymentData.get("payment_status");
            Object cfPaymentIdObj = paymentData.get("cf_payment_id");
            String paymentId = cfPaymentIdObj != null ? cfPaymentIdObj.toString() : null;
            Object paymentAmountObj = paymentData.get("payment_amount");
            BigDecimal paymentAmount = paymentAmountObj != null
                    ? new BigDecimal(paymentAmountObj.toString()) : BigDecimal.ZERO;

            log.info("Processing webhook - orderId: {}, status: {}, paymentId: {}", orderId, paymentStatus, paymentId);

            if (!"SUCCESS".equalsIgnoreCase(paymentStatus)) {
                if ("FAILED".equalsIgnoreCase(paymentStatus)) {
                    log.warn("Payment failed for orderId: {}", orderId);
                }
                return true; // authenticated; only SUCCESS credits a bill
            }

            // ---- 2. Idempotency: never credit the same Cashfree payment twice ----
            // Cashfree retries webhooks and may deliver duplicates. Dedup on the gateway's
            // unique payment id (cf_payment_id) so a replayed/duplicate event is a no-op.
            if (paymentId != null && paymentRepository.findByCashfreePaymentId(paymentId).isPresent()) {
                log.info("Duplicate webhook ignored - cashfree paymentId {} already recorded", paymentId);
                return true;
            }

            // ---- 3. Apply the credit in a retried transaction (guards against concurrent
            //          updates on the same bill via optimistic locking). ----
            final String fOrderId = orderId;
            final String fPaymentId = paymentId;
            final BigDecimal fAmount = paymentAmount;
            optimisticRetry.executeVoid("apply cashfree webhook payment",
                    () -> self.applyWebhookPayment(fOrderId, fPaymentId, fAmount));
            return true;

        } catch (Exception e) {
            // Re-throw so the controller does NOT return 200. Cashfree then retries,
            // rather than us silently losing a payment.
            log.error("Error processing payment webhook: {}", e.getMessage(), e);
            throw new BusinessException("Failed to process payment webhook");
        }
    }

    /**
     * Transactional core of the webhook credit. Re-reads the bill (fresh @Version) and
     * applies the payment; runs inside its own transaction so {@link OptimisticRetry} can
     * safely re-run it on a concurrent-update conflict. Re-checks dedup inside the
     * transaction to close the race between the outer pre-check and the commit.
     */
    @Transactional
    public void applyWebhookPayment(String orderId, String paymentId, BigDecimal paymentAmount) {
        if (paymentId != null && paymentRepository.findByCashfreePaymentId(paymentId).isPresent()) {
            log.info("Duplicate webhook ignored (in-tx) - cashfree paymentId {} already recorded", paymentId);
            return;
        }

        Optional<MaintenanceBill> billOptional = billRepository.findByCashfreeOrderId(orderId);
        if (billOptional.isEmpty()) {
            // The order id was never stored on a specific bill — this happens for a
            // "pay total outstanding" payment (created with no billId). Fall back to the
            // same unit-based, principal-then-interest allocation the /verify path uses, by
            // parsing the unit number from the order id ("MBR-{unitNumber}-{millis}").
            log.warn("No bill carries cashfree orderId {}; falling back to unit allocation.", orderId);
            applyWebhookPaymentByUnit(orderId, paymentId, paymentAmount);
            return;
        }

        // An order made for a bill that has since been carried into a later bill pays the open bill.
        MaintenanceBill bill = carryForward.openBillFor(billOptional.get());
        BigDecimal balanceBefore = bill.getBalanceAmount() != null ? bill.getBalanceAmount() : BigDecimal.ZERO;

        // Fetch the real instrument (UPI/Card/...) and bank/UTR reference from Cashfree so
        // the receipt shows the actual mode and the Transaction list shows a reference.
        CashfreePaymentDetails details = fetchCashfreePaymentDetails(orderId);

        MaintenancePayment payment = new MaintenancePayment();
        payment.setBill(bill);
        payment.setUnit(bill.getUnit());
        payment.setPaymentMode(details.mode);
        payment.setTransactionId(details.reference);
        payment.setStatus(MaintenancePayment.PaymentStatus.SUCCESS);
        payment.setCashfreePaymentId(paymentId);
        payment.setCashfreeOrderId(orderId);
        payment.setAmount(paymentAmount);
        payment.setPaymentDate(LocalDate.now());
        payment.setReceiptNumber(generateWebhookReceiptNumber());
        // Record who paid so the Transaction list shows the payer (not '-'). The webhook is a
        // server-to-server callback with no logged-in user, so resolve the payer from the bill's
        // unit: prefer the primary owner, else all owner names. The interactive /verify path sets
        // this from the authenticated owner; the webhook must do the equivalent.
        payment.setPayerName(resolvePayerName(bill.getUnit()));
        payment.setPayerType("OWNER");
        paymentRepository.save(payment);

        // Update bill totals, clamping balance so overpay can't go negative.
        BigDecimal paidSoFar = bill.getPaidAmount() != null ? bill.getPaidAmount() : BigDecimal.ZERO;
        BigDecimal newPaidAmount = paidSoFar.add(paymentAmount);
        bill.setPaidAmount(newPaidAmount);
        BigDecimal newBalance = bill.getTotalAmount().subtract(newPaidAmount).max(BigDecimal.ZERO);
        bill.setBalanceAmount(newBalance);

        if (newBalance.compareTo(BigDecimal.ZERO) <= 0) {
            bill.setStatus(MaintenanceBill.BillStatus.PAID);
        } else {
            bill.setStatus(MaintenanceBill.BillStatus.PARTIALLY_PAID);
        }

        billRepository.save(bill);

        ledgerService.record(bill, payment.getPaymentId(),
                MaintenanceLedger.EntryType.PAYMENT_APPLIED, paymentAmount,
                balanceBefore, newBalance,
                MaintenanceLedger.Source.CASHFREE_WEBHOOK, paymentId, "Cashfree webhook payment");
        log.info("Payment successful for bill: {}, amount: {}", bill.getBillId(), paymentAmount);
    }

    /**
     * Webhook fallback when no bill carries the order id (a "pay total outstanding" payment).
     * Parses the unit number from the order id ("MBR-{unitNumber}-{millis}") and allocates the
     * received amount across that unit's outstanding bills, principal-first then interest-first,
     * mirroring the authenticated /verify path. Any surplus is parked in suspense so nothing is
     * lost. Idempotency is still guaranteed by the cf_payment_id dedup check in the caller.
     */
    private void applyWebhookPaymentByUnit(String orderId, String paymentId, BigDecimal paymentAmount) {
        String unitNumber = parseUnitNumberFromOrderId(orderId);
        if (unitNumber == null) {
            log.error("Cannot parse unit from cashfree orderId {} - payment {} NOT recorded. Manual reconciliation needed.",
                    orderId, paymentId);
            return;
        }

        Unit unit = unitRepository.findByUnitNumber(unitNumber).orElse(null);
        if (unit == null) {
            log.error("No unit '{}' for cashfree orderId {} - payment {} NOT recorded. Manual reconciliation needed.",
                    unitNumber, orderId, paymentId);
            return;
        }

        List<MaintenanceBill> outstandingBills = billRepository.findOutstandingByUnit(unit.getUnitId());
        if (outstandingBills.isEmpty()) {
            log.error("Unit '{}' has no outstanding bills for cashfree orderId {} - payment {} parked in suspense.",
                    unitNumber, orderId, paymentId);
            suspenseService.createSuspenseEntry(paymentAmount, LocalDate.now(),
                    com.society.enums.PaymentMode.ONLINE.name(), orderId,
                    "Cashfree webhook payment with no outstanding bills (unit " + unitNumber + ")",
                    resolvePayerName(unit));
            return;
        }

        CashfreePaymentDetails details = fetchCashfreePaymentDetails(orderId);
        String payerName = resolvePayerName(unit);
        BigDecimal remaining = paymentAmount;
        boolean firstLine = true;

        // PASS 1: principal across all bills (oldest first)
        for (MaintenanceBill bill : outstandingBills) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) break;
            BigDecimal principalOutstanding = getPrincipalOutstanding(bill);
            if (principalOutstanding.compareTo(BigDecimal.ZERO) <= 0) continue;
            BigDecimal payForBill = remaining.min(principalOutstanding);
            recordWebhookPaymentForBill(bill, payForBill, orderId,
                    firstLine ? paymentId : null, details, payerName);
            remaining = remaining.subtract(payForBill);
            firstLine = false;
        }
        // PASS 2: interest across all bills (oldest first)
        for (MaintenanceBill bill : outstandingBills) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) break;
            BigDecimal interestOutstanding = getInterestOutstanding(bill);
            if (interestOutstanding.compareTo(BigDecimal.ZERO) <= 0) continue;
            BigDecimal payForBill = remaining.min(interestOutstanding);
            recordWebhookPaymentForBill(bill, payForBill, orderId,
                    firstLine ? paymentId : null, details, payerName);
            remaining = remaining.subtract(payForBill);
            firstLine = false;
        }

        if (remaining.compareTo(BigDecimal.ZERO) > 0) {
            suspenseService.createSuspenseEntry(remaining, LocalDate.now(),
                    com.society.enums.PaymentMode.ONLINE.name(), orderId,
                    "Overpayment from Cashfree webhook order " + orderId + " (unit " + unitNumber + ")",
                    payerName);
            log.info("Overpayment of ₹{} parked in suspense for cashfree webhook order {}", remaining, orderId);
        }
        log.info("Cashfree webhook payment recorded via unit allocation - orderId: {}, unit: {}, amount: ₹{}",
                orderId, unitNumber, paymentAmount);
    }

    /** Parse "{prefix}-{unitNumber}-{millis}" -> unitNumber. Unit numbers can contain '-'. */
    private String parseUnitNumberFromOrderId(String orderId) {
        if (orderId == null) return null;
        int firstDash = orderId.indexOf('-');
        int lastDash = orderId.lastIndexOf('-');
        if (firstDash < 0 || lastDash <= firstDash) return null;
        String unitNumber = orderId.substring(firstDash + 1, lastDash);
        return unitNumber.isBlank() ? null : unitNumber;
    }

    /**
     * Record one webhook payment line against a bill and update its totals/status. The
     * gateway payment id is attached to only the FIRST line (unique per cf_payment_id).
     */
    private void recordWebhookPaymentForBill(MaintenanceBill bill, BigDecimal payAmount, String orderId,
                                             String paymentId, CashfreePaymentDetails details, String payerName) {
        BigDecimal balanceBefore = bill.getBalanceAmount() != null ? bill.getBalanceAmount() : BigDecimal.ZERO;

        MaintenancePayment payment = new MaintenancePayment();
        payment.setBill(bill);
        payment.setUnit(bill.getUnit());
        payment.setPaymentMode(details.mode);
        payment.setTransactionId(details.reference);
        payment.setStatus(MaintenancePayment.PaymentStatus.SUCCESS);
        payment.setCashfreePaymentId(paymentId);
        payment.setCashfreeOrderId(orderId);
        payment.setAmount(payAmount);
        payment.setPaymentDate(LocalDate.now());
        payment.setReceiptNumber(generateWebhookReceiptNumber());
        payment.setPayerName(payerName);
        payment.setPayerType("OWNER");
        paymentRepository.save(payment);

        BigDecimal paidSoFar = bill.getPaidAmount() != null ? bill.getPaidAmount() : BigDecimal.ZERO;
        BigDecimal newPaidAmount = paidSoFar.add(payAmount);
        bill.setPaidAmount(newPaidAmount);
        BigDecimal newBalance = bill.getTotalAmount().subtract(newPaidAmount).max(BigDecimal.ZERO);
        bill.setBalanceAmount(newBalance);
        bill.setStatus(newBalance.compareTo(BigDecimal.ZERO) <= 0
                ? MaintenanceBill.BillStatus.PAID : MaintenanceBill.BillStatus.PARTIALLY_PAID);
        billRepository.save(bill);

        ledgerService.record(bill, payment.getPaymentId(),
                MaintenanceLedger.EntryType.PAYMENT_APPLIED, payAmount,
                balanceBefore, newBalance,
                MaintenanceLedger.Source.CASHFREE_WEBHOOK, orderId, "Cashfree webhook payment (unit allocation)");
    }

    /**
     * Resolve the payer name for a unit when there is no authenticated user (webhook path):
     * prefer the primary owner's full name, else the comma-separated list of all owner names,
     * else "Owner" as a last resort so the Transaction list never shows a bare '-'.
     */
    private String resolvePayerName(Unit unit) {
        if (unit == null) {
            return "Owner";
        }
        String primaryName = unitOwnerRepository.findPrimaryOwnerByUnitId(unit.getUnitId())
                .map(uo -> uo.getOwner() != null ? uo.getOwner().getFullName() : null)
                .filter(name -> name != null && !name.isBlank())
                .orElse(null);
        if (primaryName != null) {
            return primaryName;
        }
        String allNames = unit.getOwnerNames();
        return (allNames != null && !allNames.isBlank()) ? allNames : "Owner";
    }

    /**
     * Verify the Cashfree webhook signature.
     *
     * Cashfree computes: base64( HMAC-SHA256( timestamp + rawBody, clientSecret ) )
     * and sends it in the x-webhook-signature header (x-webhook-timestamp holds the timestamp).
     *
     * Non-prod behaviour: if Cashfree is not configured (blank secret) OUTSIDE the prod
     * profile, verification is skipped so sandbox/local testing still works. In prod a
     * blank secret or missing signature always fails closed.
     */
    private boolean isWebhookSignatureValid(String rawBody, String signature, String timestamp) {
        boolean secretConfigured = cashfreeSecretKey != null && !cashfreeSecretKey.isBlank();

        if (!secretConfigured) {
            if (isProdProfile()) {
                log.error("Cashfree secret is not configured in prod - refusing to trust webhook");
                return false;
            }
            log.warn("Cashfree secret not configured (non-prod) - skipping webhook signature check");
            return true;
        }

        if (signature == null || signature.isBlank() || timestamp == null || timestamp.isBlank()) {
            log.warn("Webhook missing signature or timestamp header");
            return false;
        }

        try {
            String payload = timestamp + rawBody;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(cashfreeSecretKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            String computed = Base64.getEncoder().encodeToString(hash);
            // Constant-time comparison to avoid timing side-channels.
            boolean matches = MessageDigest.isEqual(
                    computed.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));
            if (!matches) {
                log.warn("Webhook signature mismatch");
            }
            return matches;
        } catch (Exception e) {
            log.error("Error verifying webhook signature: {}", e.getMessage(), e);
            return false;
        }
    }

    private String generateWebhookReceiptNumber() {
        return receiptNumberService.next();
    }

    /**
     * Fetches settlement reconciliation rows from Cashfree (POST /pg/settlement/recon) for
     * settlements dated between the two dates. Each row ties a payment (order_id /
     * cf_payment_id) to a settlement (settlement_utr / settlement_date). Follows the cursor
     * until exhausted. Fails closed with a BusinessException when the gateway is not configured
     * or the call fails, so the accountant never receives a silently incomplete report.
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> fetchSettlementRecon(java.time.LocalDate start, java.time.LocalDate end) {
        if (cashfreeAppId == null || cashfreeAppId.isBlank()) {
            throw new BusinessException("Cashfree is not configured, so settlement data cannot be fetched.");
        }
        List<Map<String, Object>> all = new ArrayList<>();
        String cursor = null;
        try {
            RestTemplate restTemplate = new RestTemplate();
            String url = getBaseApiUrl() + "/settlement/recon";
            HttpHeaders headers = new HttpHeaders();
            headers.set("x-client-id", cashfreeAppId);
            headers.set("x-client-secret", cashfreeSecretKey);
            headers.set("x-api-version", apiVersion);
            headers.setContentType(MediaType.APPLICATION_JSON);

            for (int page = 0; page < 200; page++) {
                Map<String, Object> pagination = new LinkedHashMap<>();
                pagination.put("limit", 1000);
                if (cursor != null) pagination.put("cursor", cursor);
                Map<String, Object> filters = new LinkedHashMap<>();
                filters.put("start_date", start + "T00:00:00Z");
                filters.put("end_date", end + "T23:59:59Z");
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("pagination", pagination);
                body.put("filters", filters);

                ResponseEntity<Map> response = restTemplate.exchange(
                        url, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
                Map<String, Object> resp = response.getBody();
                if (resp == null) break;
                Object data = resp.get("data");
                if (data instanceof List<?> rows) {
                    for (Object r : rows) {
                        if (r instanceof Map<?, ?> m) all.add((Map<String, Object>) m);
                    }
                }
                Object next = resp.get("cursor");
                if (next == null || String.valueOf(next).isBlank() || !(data instanceof List<?> l && !l.isEmpty())) break;
                cursor = String.valueOf(next);
            }
            return all;
        } catch (Exception e) {
            log.error("Cashfree settlement recon failed: {}", e.getMessage(), e);
            throw new BusinessException("Could not fetch settlement details from Cashfree: " + e.getMessage());
        }
    }

    public Map<String, Object> getPaymentStatus(String orderId) {
        if (cashfreeAppId == null || cashfreeAppId.isBlank()) {
            if (isProdProfile()) {
                // Never fabricate a PAID status in production. Failing closed means a
                // misconfigured gateway blocks payment confirmation instead of auto-confirming.
                throw new BusinessException("Cashfree payment gateway is not configured. Contact society admin.");
            }
            log.warn("Cashfree is not configured. Returning mock payment status for orderId: {}", orderId);
            Map<String, Object> mockStatus = new LinkedHashMap<>();
            mockStatus.put("order_id", orderId);
            mockStatus.put("order_status", "PAID");
            mockStatus.put("message", "Mock payment status - Cashfree not configured");
            return mockStatus;
        }

        try {
            RestTemplate restTemplate = new RestTemplate();
            String url = getBaseApiUrl() + "/orders/" + orderId;

            HttpHeaders headers = new HttpHeaders();
            headers.set("x-client-id", cashfreeAppId);
            headers.set("x-client-secret", cashfreeSecretKey);
            headers.set("x-api-version", apiVersion);
            headers.setContentType(MediaType.APPLICATION_JSON);

            HttpEntity<Void> entity = new HttpEntity<>(headers);

            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET, entity, Map.class);

            if (response.getStatusCode() == HttpStatus.OK) {
                return response.getBody();
            } else {
                log.error("Cashfree API returned non-success status for getPaymentStatus: {}", response.getStatusCode());
                Map<String, Object> errorResult = new LinkedHashMap<>();
                errorResult.put("order_id", orderId);
                errorResult.put("error", "Failed to fetch payment status");
                return errorResult;
            }

        } catch (Exception e) {
            log.error("Error fetching payment status for orderId: {}. Error: {}", orderId, e.getMessage(), e);
            Map<String, Object> errorResult = new LinkedHashMap<>();
            errorResult.put("order_id", orderId);
            errorResult.put("error", e.getMessage());
            return errorResult;
        }
    }

    /**
     * Holds the real instrument and gateway reference for a Cashfree payment, used to
     * enrich the recorded {@link MaintenancePayment} (so the receipt shows UPI/Card/etc.
     * and the Transaction list shows a reference instead of a blank).
     */
    public static final class CashfreePaymentDetails {
        public final MaintenancePayment.PaymentMode mode;   // never null (falls back to CASHFREE_LINK)
        public final String reference;                      // bank/UTR ref or cf_payment_id; may be null
        CashfreePaymentDetails(MaintenancePayment.PaymentMode mode, String reference) {
            this.mode = mode;
            this.reference = reference;
        }
    }

    /**
     * Fetches the successful payment for an order from Cashfree's
     * {@code GET /orders/{orderId}/payments} API and extracts the real instrument
     * (UPI/Card/Net Banking/Wallet) and a human-meaningful reference (bank reference /
     * UTR, else the Cashfree payment id). Best-effort: on any error or when the gateway
     * is not configured, returns a sensible fallback ({@code CASHFREE_LINK}, null ref)
     * so a lookup failure never blocks recording the payment.
     */
    @SuppressWarnings("unchecked")
    public CashfreePaymentDetails fetchCashfreePaymentDetails(String orderId) {
        MaintenancePayment.PaymentMode fallbackMode = MaintenancePayment.PaymentMode.CASHFREE_LINK;
        if (orderId == null || cashfreeAppId == null || cashfreeAppId.isBlank()) {
            return new CashfreePaymentDetails(fallbackMode, null);
        }
        try {
            RestTemplate restTemplate = new RestTemplate();
            String url = getBaseApiUrl() + "/orders/" + orderId + "/payments";

            HttpHeaders headers = new HttpHeaders();
            headers.set("x-client-id", cashfreeAppId);
            headers.set("x-client-secret", cashfreeSecretKey);
            headers.set("x-api-version", apiVersion);
            headers.setContentType(MediaType.APPLICATION_JSON);

            ResponseEntity<List> response = restTemplate.exchange(
                    url, HttpMethod.GET, new HttpEntity<>(headers), List.class);

            List<Map<String, Object>> payments = response.getBody();
            if (payments == null || payments.isEmpty()) {
                return new CashfreePaymentDetails(fallbackMode, null);
            }

            // Prefer the SUCCESS payment; else take the first entry.
            Map<String, Object> pay = payments.stream()
                    .filter(p -> "SUCCESS".equalsIgnoreCase(String.valueOf(p.get("payment_status"))))
                    .findFirst()
                    .orElse(payments.get(0));

            MaintenancePayment.PaymentMode mode = mapCashfreeMethod(pay.get("payment_method"));
            String reference = extractCashfreeReference(pay);
            return new CashfreePaymentDetails(mode != null ? mode : fallbackMode, reference);
        } catch (Exception e) {
            log.warn("Could not fetch Cashfree payment details for order {}: {}", orderId, e.toString());
            return new CashfreePaymentDetails(fallbackMode, null);
        }
    }

    /**
     * Maps Cashfree's {@code payment_method} object (e.g. {@code {"upi": {...}}},
     * {@code {"card": {...}}}, {@code {"netbanking": {...}}}, {@code {"app"/"wallet": {...}}})
     * to our {@link MaintenancePayment.PaymentMode}. Card/Net Banking/Wallet have no exact
     * enum value, so they stay as {@code CASHFREE_LINK} (still clearly an online payment)
     * while UPI — the common case — maps to {@code UPI}.
     */
    @SuppressWarnings("unchecked")
    private MaintenancePayment.PaymentMode mapCashfreeMethod(Object paymentMethod) {
        if (!(paymentMethod instanceof Map)) {
            return MaintenancePayment.PaymentMode.CASHFREE_LINK;
        }
        Map<String, Object> m = (Map<String, Object>) paymentMethod;
        if (m.containsKey("upi")) {
            return MaintenancePayment.PaymentMode.UPI;
        }
        // card / netbanking / wallet / app: keep the online-gateway marker.
        return MaintenancePayment.PaymentMode.CASHFREE_LINK;
    }

    /**
     * Pulls a meaningful reference from a Cashfree payment entry: the bank reference / UTR
     * when present (what residents recognise on their statement), else the UPI txn id, else
     * the Cashfree payment id.
     */
    @SuppressWarnings("unchecked")
    private String extractCashfreeReference(Map<String, Object> pay) {
        Object bankRef = pay.get("bank_reference");
        if (bankRef != null && !String.valueOf(bankRef).isBlank()) {
            return String.valueOf(bankRef);
        }
        Object method = pay.get("payment_method");
        if (method instanceof Map) {
            Object upi = ((Map<String, Object>) method).get("upi");
            if (upi instanceof Map) {
                Object utr = ((Map<String, Object>) upi).get("utr");
                if (utr != null && !String.valueOf(utr).isBlank()) {
                    return String.valueOf(utr);
                }
            }
        }
        Object cfId = pay.get("cf_payment_id");
        return cfId != null ? String.valueOf(cfId) : null;
    }

    public Map<String, Object> generateWhatsAppShareLink(MaintenanceBill bill) {
        String paymentLink = bill.getPaymentLink();

        if (paymentLink == null || paymentLink.isBlank()) {
            Map<String, Object> paymentData = createPaymentLink(bill);
            paymentLink = (String) paymentData.get("paymentLink");
        }

        String unitNumber = bill.getUnit().getUnitNumber();
        String month = Month.of(bill.getBillMonth()).name();
        int year = bill.getBillYear();
        BigDecimal amount = bill.getBalanceAmount();

        String message = String.format(
                "Dear Owner of %s, your maintenance bill for %s %d of Rs.%s is due. Pay online: %s",
                unitNumber, month, year, amount.toPlainString(), paymentLink
        );

        String encodedMessage = URLEncoder.encode(message, StandardCharsets.UTF_8);

        // Get owner's phone number from unit owners
        String ownerPhone = null;
        com.society.module.owner.entity.Owner primaryOwner = bill.getUnit().getPrimaryOwner();
        if (primaryOwner != null && primaryOwner.getContactNumber() != null
                && !primaryOwner.getContactNumber().isBlank()) {
            ownerPhone = primaryOwner.getContactNumber();
            // Add country code if not present
            if (!ownerPhone.startsWith("+") && !ownerPhone.startsWith("91")) {
                ownerPhone = "91" + ownerPhone;
            }
        }

        // Build WhatsApp link with phone number (sends directly to that contact)
        String whatsappLink;
        if (ownerPhone != null) {
            whatsappLink = "https://wa.me/" + ownerPhone + "?text=" + encodedMessage;
        } else {
            whatsappLink = "https://wa.me/?text=" + encodedMessage;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("whatsappLink", whatsappLink);
        result.put("ownerPhone", ownerPhone);
        result.put("message", message);
        result.put("unitNumber", unitNumber);
        return result;
    }

    // ======================== MEMBER CHECKOUT FLOW ========================

    /**
     * Create a Cashfree order for member portal checkout.
     * Returns payment_session_id for Cashfree JS SDK.
     */
    @Transactional
    public PaymentOrderResponse createMemberOrder(Long ownerId, CreatePaymentOrderRequest request) {
        if (cashfreeAppId == null || cashfreeAppId.isBlank()) {
            throw new BusinessException("Cashfree payment gateway is not configured. Contact society admin.");
        }

        boolean owns = unitOwnerRepository.existsByUnit_UnitIdAndOwner_OwnerId(request.getUnitId(), ownerId);
        if (!owns) {
            throw new BusinessException("You don't have access to this unit");
        }

        Owner owner = ownerRepository.findById(ownerId)
                .orElseThrow(() -> new BusinessException("Owner not found"));

        UnitOwner unitOwner = unitOwnerRepository.findByOwner_OwnerId(ownerId).stream()
                .filter(uo -> uo.getUnit().getUnitId().equals(request.getUnitId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException("Unit not found"));

        Unit unit = unitOwner.getUnit();

        BigDecimal totalOutstanding = billRepository.getTotalOutstandingByUnit(request.getUnitId());
        if (totalOutstanding == null) totalOutstanding = BigDecimal.ZERO;

        if (request.getAmount().compareTo(totalOutstanding) > 0) {
            throw new BusinessException("Payment amount exceeds total outstanding");
        }

        try {
            RestTemplate restTemplate = new RestTemplate();
            String url = getBaseApiUrl() + "/orders";

            HttpHeaders headers = new HttpHeaders();
            headers.set("x-client-id", cashfreeAppId);
            headers.set("x-client-secret", cashfreeSecretKey);
            headers.set("x-api-version", apiVersion);
            headers.setContentType(MediaType.APPLICATION_JSON);

            log.info("Cashfree createMemberOrder - URL: {}, appId: {}, secretKey: {}...",
                    url, cashfreeAppId, cashfreeSecretKey != null && cashfreeSecretKey.length() > 10
                            ? cashfreeSecretKey.substring(0, 10) + "***" : "null");

            String orderId = "MBR-" + unit.getUnitNumber() + "-" + System.currentTimeMillis();

            Map<String, Object> customerDetails = new LinkedHashMap<>();
            customerDetails.put("customer_id", "OWNER-" + ownerId);
            customerDetails.put("customer_name", owner.getFullName());
            customerDetails.put("customer_phone", owner.getContactNumber() != null ? owner.getContactNumber() : "9999999999");
            if (owner.getEmail() != null && !owner.getEmail().isBlank()) {
                customerDetails.put("customer_email", owner.getEmail());
            }

            Map<String, Object> orderMeta = new LinkedHashMap<>();
            orderMeta.put("return_url", returnUrl + "?order_id={order_id}");
            orderMeta.put("notify_url", notifyUrl);

            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("order_id", orderId);
            requestBody.put("order_amount", request.getAmount().setScale(2, RoundingMode.HALF_UP).doubleValue());
            requestBody.put("order_currency", "INR");
            requestBody.put("customer_details", customerDetails);
            requestBody.put("order_meta", orderMeta);
            requestBody.put("order_note", "Maintenance Payment - " + unit.getUnitNumber());

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);
            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.POST, entity, Map.class);

            if (response.getStatusCode() == HttpStatus.OK || response.getStatusCode() == HttpStatus.CREATED) {
                Map<String, Object> responseBody = response.getBody();
                String cfOrderId = (String) responseBody.get("order_id");
                String paymentSessionId = (String) responseBody.get("payment_session_id");

                // Store order ID on bill if specific bill
                if (request.getBillId() != null) {
                    MaintenanceBill bill = billRepository.findById(request.getBillId()).orElse(null);
                    if (bill != null) {
                        bill.setCashfreeOrderId(cfOrderId);
                        billRepository.save(bill);
                    }
                }

                log.info("Cashfree order created for member - orderId: {}, amount: ₹{}, unit: {}",
                        cfOrderId, request.getAmount(), unit.getUnitNumber());

                return PaymentOrderResponse.builder()
                        .gateway("CASHFREE")
                        .cashfreeOrderId(cfOrderId)
                        .cashfreePaymentSessionId(paymentSessionId)
                        .cashfreeMode("sandbox".equalsIgnoreCase(cashfreeEnv) ? "sandbox" : "production")
                        .amount(request.getAmount())
                        .currency("INR")
                        .receipt(orderId)
                        .ownerName(owner.getFullName())
                        .email(owner.getEmail())
                        .phone(owner.getContactNumber())
                        .unitNumber(unit.getUnitNumber())
                        .description("Maintenance Payment - " + unit.getUnitNumber())
                        .build();
            } else {
                throw new BusinessException("Failed to create Cashfree order. Status: " + response.getStatusCode());
            }

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to create Cashfree order: {}", e.getMessage(), e);
            throw new BusinessException("Failed to create payment order. Please try again.");
        }
    }

    /**
     * Verify Cashfree payment by checking order status and record the payment.
     */
    /**
     * Public entry: verifies payment status with Cashfree (external call, NOT retried),
     * then applies the allocation in a retried transaction so concurrent updates to the
     * same bills can't cause a lost update.
     */
    public MaintenancePayment verifyAndRecordMemberPayment(Long ownerId, VerifyPaymentRequest request) {
        boolean owns = unitOwnerRepository.existsByUnit_UnitIdAndOwner_OwnerId(request.getUnitId(), ownerId);
        if (!owns) {
            throw new BusinessException("You don't have access to this unit");
        }

        // Check order status with Cashfree API (external, outside any transaction/retry)
        Map<String, Object> orderStatus = getPaymentStatus(request.getCashfreeOrderId());
        String status = (String) orderStatus.get("order_status");

        if (!"PAID".equalsIgnoreCase(status)) {
            // If the webhook already recorded this payment (UPI often confirms server-side a
            // moment before/after the browser returns), treat it as success rather than failure.
            Optional<MaintenancePayment> alreadyRecorded =
                    paymentRepository.findByCashfreeOrderId(request.getCashfreeOrderId());
            if (alreadyRecorded.isPresent()) {
                log.info("Order {} not yet PAID at gateway but already recorded (webhook); returning success.",
                        request.getCashfreeOrderId());
                return alreadyRecorded.get();
            }
            // ACTIVE/PENDING means the money may be mid-settlement (common with UPI). This is
            // NOT a failure — the webhook will confirm it. Signal "still processing" distinctly
            // so the member sees a reassuring "being confirmed" screen, not "Payment Failed".
            if (status == null || "ACTIVE".equalsIgnoreCase(status) || "PENDING".equalsIgnoreCase(status)) {
                throw new PaymentPendingException(
                        "Your payment is being confirmed. If money was debited, it will reflect shortly — "
                        + "no need to pay again. Check back in a few minutes or contact the society office.");
            }
            // Any other status (EXPIRED/FAILED/TERMINATED) is a genuine non-success.
            throw new BusinessException("Payment not completed. Current status: " + status
                    + ". If money was debited it will be auto-refunded by the bank; otherwise please try again.");
        }

        return optimisticRetry.execute("record cashfree member payment",
                () -> self.applyMemberPayment(ownerId, request));
    }

    @Transactional
    public MaintenancePayment applyMemberPayment(Long ownerId, VerifyPaymentRequest request) {
        // Idempotency: the webhook (server-to-server) may have already recorded this payment
        // before the browser /verify call ran. That is SUCCESS, not an error — return the
        // existing payment so the member sees a success screen instead of a scary
        // "already recorded" failure. Dedup is keyed on the Cashfree order id.
        Optional<MaintenancePayment> existing =
                paymentRepository.findByCashfreeOrderId(request.getCashfreeOrderId());
        if (existing.isPresent()) {
            log.info("Cashfree order {} already recorded (likely via webhook); returning existing payment to /verify.",
                    request.getCashfreeOrderId());
            return existing.get();
        }

        Owner owner = ownerRepository.findById(ownerId)
                .orElseThrow(() -> new BusinessException("Owner not found"));

        // Use same principal-first, interest-second allocation as Razorpay
        List<MaintenanceBill> outstandingBills = billRepository.findOutstandingByUnit(request.getUnitId());
        if (outstandingBills.isEmpty()) {
            throw new BusinessException("No outstanding bills found to apply payment.");
        }

        BigDecimal remainingAmount = request.getAmount();
        MaintenancePayment lastPayment = null;

        // PASS 1: Pay ALL principal across all bills (oldest first)
        for (MaintenanceBill bill : outstandingBills) {
            if (remainingAmount.compareTo(BigDecimal.ZERO) <= 0) break;
            BigDecimal principalOutstanding = getPrincipalOutstanding(bill);
            if (principalOutstanding.compareTo(BigDecimal.ZERO) <= 0) continue;

            BigDecimal payForBill = remainingAmount.min(principalOutstanding);
            lastPayment = recordCashfreePayment(bill, payForBill, request, owner);
            remainingAmount = remainingAmount.subtract(payForBill);
        }

        // PASS 2: Pay ALL interest across all bills (oldest first)
        for (MaintenanceBill bill : outstandingBills) {
            if (remainingAmount.compareTo(BigDecimal.ZERO) <= 0) break;
            BigDecimal interestOutstanding = getInterestOutstanding(bill);
            if (interestOutstanding.compareTo(BigDecimal.ZERO) <= 0) continue;

            BigDecimal payForBill = remainingAmount.min(interestOutstanding);
            lastPayment = recordCashfreePayment(bill, payForBill, request, owner);
            remainingAmount = remainingAmount.subtract(payForBill);
        }

        if (lastPayment == null) {
            throw new BusinessException("No outstanding bills found to apply payment.");
        }

        // Overpayment: park any leftover in an UNASSIGNED suspense entry instead of dropping it.
        if (remainingAmount.compareTo(BigDecimal.ZERO) > 0) {
            suspenseService.createSuspenseEntry(
                    remainingAmount, LocalDate.now(),
                    com.society.enums.PaymentMode.ONLINE.name(), request.getCashfreeOrderId(),
                    "Overpayment from Cashfree order " + request.getCashfreeOrderId()
                            + " (unit " + request.getUnitId() + ")",
                    owner.getFullName());
            log.info("Overpayment of ₹{} parked in suspense for cashfree order {}",
                    remainingAmount, request.getCashfreeOrderId());
        }

        log.info("Cashfree payment verified and recorded - orderId: {}, amount: ₹{}, unit: {}",
                request.getCashfreeOrderId(), request.getAmount(), request.getUnitId());

        return lastPayment;
    }

    private MaintenancePayment recordCashfreePayment(MaintenanceBill bill, BigDecimal payAmount,
                                                      VerifyPaymentRequest request, Owner owner) {
        String receiptNumber = receiptNumberService.next();
        BigDecimal balanceBefore = bill.getBalanceAmount() != null ? bill.getBalanceAmount() : BigDecimal.ZERO;

        // Real instrument + bank/UTR reference from Cashfree (falls back gracefully).
        CashfreePaymentDetails details = fetchCashfreePaymentDetails(request.getCashfreeOrderId());

        MaintenancePayment payment = MaintenancePayment.builder()
                .bill(bill)
                .unit(bill.getUnit())
                .amount(payAmount)
                .paymentDate(LocalDate.now())
                .paymentMode(details.mode)
                .transactionId(details.reference)
                .cashfreeOrderId(request.getCashfreeOrderId())
                .payerName(owner.getFullName())
                .payerType("OWNER")
                .receiptNumber(receiptNumber)
                .status(MaintenancePayment.PaymentStatus.SUCCESS)
                .remarks(request.getDiscountAmount() != null && request.getDiscountAmount().compareTo(java.math.BigDecimal.ZERO) > 0
                        ? "Online payment via Cashfree (discount applied)" : "Online payment via Cashfree")
                .originalAmount(request.getDiscountAmount() != null && request.getDiscountAmount().compareTo(java.math.BigDecimal.ZERO) > 0
                        ? payAmount.add(request.getDiscountAmount()) : null)
                .discountPercent(request.getDiscountAmount() != null && request.getDiscountAmount().compareTo(java.math.BigDecimal.ZERO) > 0
                        ? request.getDiscountAmount().multiply(new java.math.BigDecimal("100")).divide(payAmount.add(request.getDiscountAmount()), 2, java.math.RoundingMode.HALF_UP) : null)
                .discountAmount(request.getDiscountAmount() != null && request.getDiscountAmount().compareTo(java.math.BigDecimal.ZERO) > 0
                        ? request.getDiscountAmount() : null)
                .build();
        paymentRepository.save(payment);

        BigDecimal paidSoFar = bill.getPaidAmount() != null ? bill.getPaidAmount() : BigDecimal.ZERO;
        BigDecimal newPaidAmount = paidSoFar.add(payAmount);
        bill.setPaidAmount(newPaidAmount);
        bill.setBalanceAmount(bill.getTotalAmount().subtract(newPaidAmount).max(BigDecimal.ZERO));

        if (bill.getBalanceAmount().compareTo(BigDecimal.ZERO) <= 0) {
            bill.setStatus(MaintenanceBill.BillStatus.PAID);
            bill.setBalanceAmount(BigDecimal.ZERO);
        } else {
            bill.setStatus(MaintenanceBill.BillStatus.PARTIALLY_PAID);
        }
        billRepository.save(bill);

        ledgerService.record(bill, payment.getPaymentId(),
                MaintenanceLedger.EntryType.PAYMENT_APPLIED, payAmount,
                balanceBefore, bill.getBalanceAmount(),
                MaintenanceLedger.Source.CASHFREE_MEMBER, request.getCashfreeOrderId(),
                "Cashfree member payment");

        return payment;
    }

    private BigDecimal getPrincipalOutstanding(MaintenanceBill bill) {
        BigDecimal currentCharges = bill.getAmount() != null ? bill.getAmount() : BigDecimal.ZERO;
        BigDecimal arrears = bill.getPreviousArrears() != null ? bill.getPreviousArrears() : BigDecimal.ZERO;
        BigDecimal lateFee = bill.getLateFee() != null ? bill.getLateFee() : BigDecimal.ZERO;
        // "Less: Adjustment" settles against principal first so principal+interest buckets
        // always sum to the bill's (adjusted) total.
        BigDecimal adjustment = bill.getAdjustment() != null ? bill.getAdjustment() : BigDecimal.ZERO;
        // Late fee is a fixed charge, settled with principal (before interest).
        BigDecimal totalPrincipal = currentCharges.add(arrears).add(lateFee).subtract(adjustment).subtract(creditApplied(bill)).max(BigDecimal.ZERO);
        BigDecimal paidSoFar = bill.getPaidAmount() != null ? bill.getPaidAmount() : BigDecimal.ZERO;
        return totalPrincipal.subtract(paidSoFar).max(BigDecimal.ZERO).min(openBalance(bill));
    }

    private BigDecimal getInterestOutstanding(MaintenanceBill bill) {
        BigDecimal interest = bill.getInterestOnArrears() != null ? bill.getInterestOnArrears() : BigDecimal.ZERO;
        if (interest.compareTo(BigDecimal.ZERO) <= 0) return BigDecimal.ZERO;

        BigDecimal currentCharges = bill.getAmount() != null ? bill.getAmount() : BigDecimal.ZERO;
        BigDecimal arrears = bill.getPreviousArrears() != null ? bill.getPreviousArrears() : BigDecimal.ZERO;
        BigDecimal lateFee = bill.getLateFee() != null ? bill.getLateFee() : BigDecimal.ZERO;
        BigDecimal adjustment = bill.getAdjustment() != null ? bill.getAdjustment() : BigDecimal.ZERO;
        BigDecimal totalPrincipal = currentCharges.add(arrears).add(lateFee).subtract(adjustment).subtract(creditApplied(bill)).max(BigDecimal.ZERO);
        BigDecimal paidSoFar = bill.getPaidAmount() != null ? bill.getPaidAmount() : BigDecimal.ZERO;
        BigDecimal paidTowardsInterest = paidSoFar.subtract(totalPrincipal).max(BigDecimal.ZERO);
        return interest.subtract(paidTowardsInterest).max(BigDecimal.ZERO).min(openBalance(bill));
    }

    /** Advance credit already applied on the bill ("Less: Advance Credit Applied"); it is not owed. */
    private static BigDecimal creditApplied(MaintenanceBill bill) {
        return bill.getCreditApplied() != null ? bill.getCreditApplied() : BigDecimal.ZERO;
    }

    /**
     * What is still payable on the bill. A payment line must never exceed it: a bill fully
     * covered by advance credit (total 0) would otherwise take money meant for a later bill.
     */
    private static BigDecimal openBalance(MaintenanceBill bill) {
        return bill.getBalanceAmount() != null ? bill.getBalanceAmount().max(BigDecimal.ZERO) : BigDecimal.ZERO;
    }
}
