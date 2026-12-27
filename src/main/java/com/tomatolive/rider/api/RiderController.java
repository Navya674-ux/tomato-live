package com.tomatolive.rider.api;

import com.tomatolive.dispatch.api.DispatchDtos.DispatchOfferResponse;
import com.tomatolive.dispatch.api.DispatchDtos.LocationUpdateRequest;
import com.tomatolive.dispatch.api.DispatchDtos.OfferAcceptResponse;
import com.tomatolive.dispatch.api.DispatchDtos.RiderLocationResponse;
import com.tomatolive.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.dispatch.service.DispatchService;
import com.tomatolive.rider.service.RiderLocationService;
import com.tomatolive.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Riders & Dispatch", description = "Rider GPS ingestion and offer-based dispatch endpoints")
public class RiderController {

    private final RiderLocationService locationService;
    private final DispatchService dispatchService;

    public RiderController(RiderLocationService locationService, DispatchService dispatchService) {
        this.locationService = locationService;
        this.dispatchService = dispatchService;
    }

    @PostMapping("/{id}/location")
    @Operation(summary = "Update rider GPS coordinates (marks rider ONLINE, refreshes 60s Redis TTL)")
    public ResponseEntity<RiderLocationResponse> updateLocation(
            @PathVariable Long id,
            @Valid @RequestBody LocationUpdateRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(locationService.updateLocation(id, request, principal));
    }

    @GetMapping("/{id}/offers")
    @Operation(summary = "List dispatch offers for a rider")
    public ResponseEntity<List<DispatchOfferResponse>> listOffers(
            @PathVariable Long id,
            @RequestParam(required = false) DispatchOfferStatus status,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(dispatchService.getOffersForRider(id, status, principal));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    @Operation(summary = "Accept a dispatch offer within 30s (concurrency-safe, capacity-checked)")
    public ResponseEntity<OfferAcceptResponse> acceptOffer(
            @PathVariable Long id,
            @PathVariable Long offerId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(dispatchService.acceptOffer(id, offerId, principal));
    }

    @PostMapping("/{id}/offers/{offerId}/reject")
    @Operation(summary = "Reject a pending dispatch offer and requeue for the next nearest rider")
    public ResponseEntity<DispatchOfferResponse> rejectOffer(
            @PathVariable Long id,
            @PathVariable Long offerId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(dispatchService.rejectOffer(id, offerId, principal));
    }
}
