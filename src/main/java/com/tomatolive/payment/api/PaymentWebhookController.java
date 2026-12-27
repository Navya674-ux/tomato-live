package com.tomatolive.payment.api;

import com.tomatolive.payment.service.PaymentWebhookService;
import com.tomatolive.payment.service.PaymentWebhookService.PaymentWebhookResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "HMAC-verified idempotent payment webhooks")
public class PaymentWebhookController {

    public static final String SIGNATURE_HEADER = "X-Webhook-Signature";

    private final PaymentWebhookService webhookService;

    public PaymentWebhookController(PaymentWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping("/webhook")
    @Operation(summary = "Process an idempotent, HMAC-SHA256 verified payment webhook")
    public ResponseEntity<PaymentWebhookResponse> handleWebhook(
            @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
            @RequestBody String rawPayload
    ) {
        return ResponseEntity.ok(webhookService.processWebhook(rawPayload, signature));
    }
}
