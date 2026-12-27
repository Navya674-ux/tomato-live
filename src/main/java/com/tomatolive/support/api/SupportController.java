package com.tomatolive.support.api;

import com.tomatolive.security.UserPrincipal;
import com.tomatolive.support.service.SupportService;
import com.tomatolive.support.service.SupportService.SupportAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@Tag(name = "Support", description = "Order-grounded support Q&A endpoint")
public class SupportController {

    private final SupportService supportService;

    public SupportController(SupportService supportService) {
        this.supportService = supportService;
    }

    public record SupportAskRequest(
            @NotBlank @Size(max = 1000) String question,
            Long orderId
    ) {
    }

    @PostMapping("/ask")
    @Operation(summary = "Ask a question grounded in real order, dispatch, payment, and policy state")
    public ResponseEntity<SupportAnswer> ask(
            @Valid @RequestBody SupportAskRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(supportService.ask(request.question(), request.orderId(), principal));
    }
}
