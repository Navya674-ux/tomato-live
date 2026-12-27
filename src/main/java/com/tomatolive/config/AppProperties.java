package com.tomatolive.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @Valid @NotNull Jwt jwt,
        @Valid @NotNull Dispatch dispatch,
        @Valid @NotNull Tracking tracking,
        @Valid @NotNull Pricing pricing,
        @Valid @NotNull Payment payment,
        @Valid @NotNull Eval eval,
        @Valid @NotNull Cors cors
) {
    public record Jwt(
            @NotBlank @Size(min = 32, message = "JWT secret must be at least 32 characters") String secret,
            @Positive long expirationSeconds,
            @NotBlank String issuer
    ) {}

    public record Dispatch(
            @Positive long offerTtlSeconds,
            @Positive long riderOfflineSeconds,
            @Positive double searchRadiusKm,
            @Min(1) int maxCandidates,
            @Positive long pollIntervalMs,
            @Positive long retryDelaySeconds,
            @Min(1) int maxAttempts
    ) {}

    public record Tracking(
            @Positive long sseTimeoutMs,
            @Positive long heartbeatIntervalMs,
            @Positive long ticketTtlSeconds,
            @NotBlank String redisChannel
    ) {}

    public record Pricing(
            @NotNull @DecimalMin("0.00") BigDecimal deliveryFee,
            @NotNull @DecimalMin("0.00") BigDecimal taxRate
    ) {}

    public record Payment(
            @NotBlank String webhookSecret,
            boolean signatureRequired
    ) {}

    public record Eval(
            boolean enabled,
            String apiKey
    ) {}

    public record Cors(
            List<String> allowedOrigins
    ) {}
}
