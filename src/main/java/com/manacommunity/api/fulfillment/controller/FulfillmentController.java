package com.manacommunity.api.fulfillment.controller;

import com.manacommunity.api.fulfillment.dto.FulfillmentDtos.*;
import com.manacommunity.api.fulfillment.service.FulfillmentService;
import com.manacommunity.api.fulfillment.service.OrderTrackingAccess;
import com.manacommunity.common.user.model.AppUser;
import com.manacommunity.common.user.security.UserPrincipal;
import com.manacommunity.api.user.service.LoggedInUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/fulfillment", "/api/v1/fulfillment"})
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class FulfillmentController {

    private final FulfillmentService fulfillmentService;
    private final OrderTrackingAccess access;
    private final LoggedInUserService loggedInUserService;

    @GetMapping("/{orderId}/timeline")
    public ResponseEntity<List<FulfillmentEventResponse>> getTimeline(
            @PathVariable String orderId,
            @AuthenticationPrincipal UserPrincipal principal) {
        access.requireView(loggedInUserService.resolve(principal), orderId);
        return ResponseEntity.ok(fulfillmentService.getTimeline(orderId));
    }

    @GetMapping("/{orderId}/status")
    public ResponseEntity<Map<String, String>> getCurrentStatus(
            @PathVariable String orderId,
            @AuthenticationPrincipal UserPrincipal principal) {
        access.requireView(loggedInUserService.resolve(principal), orderId);
        return ResponseEntity.ok(Map.of("status", fulfillmentService.getCurrentStatus(orderId)));
    }

    @GetMapping("/{orderId}/delivery")
    public ResponseEntity<DeliveryStatusResponse> getDeliveryAssignment(
            @PathVariable String orderId,
            @AuthenticationPrincipal UserPrincipal principal) {
        access.requireView(loggedInUserService.resolve(principal), orderId);
        return fulfillmentService.getDeliveryAssignment(orderId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/{orderId}/event")
    public ResponseEntity<FulfillmentEventResponse> recordEvent(
            @PathVariable String orderId,
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody RecordEventRequest req) {
        AppUser user = loggedInUserService.resolve(principal);
        OrderTrackingAccess.Access part = access.requireProgress(user, orderId);
        return ResponseEntity.ok(fulfillmentService.recordEvent(
                orderId, req.orderType(), part.communityId(),
                req.eventType(), user.getId(), part.role(), req.note()));
    }

    @PostMapping("/{orderId}/assign-delivery")
    public ResponseEntity<DeliveryStatusResponse> assignDelivery(
            @PathVariable String orderId,
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody AssignDeliveryRequest req) {
        OrderTrackingAccess.Access part = access.requireDeliveryChoice(loggedInUserService.resolve(principal), orderId);
        return ResponseEntity.ok(fulfillmentService.assignDelivery(
                orderId, part.communityId(),
                req.deliveryPersonId(), req.deliveryPersonName(),
                req.deliveryPersonPhone(), req.estimatedArrival()));
    }
}
