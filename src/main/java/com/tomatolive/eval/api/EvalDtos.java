package com.tomatolive.eval.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.List;

public final class EvalDtos {

    private EvalDtos() {
    }

    @Schema(description = "Batch evaluation actor provisioning request")
    public record EvalActorsRequest(
            @Schema(description = "Number of rider actors to create", example = "2")
            @Min(0) @Max(100) int riders,

            @Schema(description = "Number of restaurant actors to create", example = "2")
            @Min(0) @Max(100) int restaurants,

            @Schema(description = "Number of customer actors to create", example = "2")
            @Min(0) @Max(100) int customers,

            @Schema(description = "Reference coordinate near which riders and restaurants are seeded")
            @Valid @NotNull Coordinates near,

            @Schema(description = "Carrying capacity assigned to each provisioned rider", example = "2")
            @JsonProperty("rider_capacity")
            @Min(1) @Max(50) Integer riderCapacity
    ) {
    }

    @Schema(description = "Geographic coordinate")
    public record Coordinates(
            @Schema(example = "12.9716")
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal lat,

            @Schema(example = "77.5946")
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal lng
    ) {
    }

    @Schema(description = "Provisioned evaluation actors with JWT access tokens")
    public record EvalActorsResponse(
            List<RiderActor> riders,
            List<RestaurantActor> restaurants,
            List<CustomerActor> customers
    ) {
    }

    @Schema(description = "Provisioned rider actor")
    public record RiderActor(
            @Schema(example = "1") String id,
            String token,
            @Schema(example = "2") int capacity
    ) {
    }

    @Schema(description = "Provisioned restaurant actor")
    public record RestaurantActor(
            @Schema(example = "1") String id,
            String token
    ) {
    }

    @Schema(description = "Provisioned customer actor")
    public record CustomerActor(
            @Schema(example = "1") String id,
            String token
    ) {
    }
}
