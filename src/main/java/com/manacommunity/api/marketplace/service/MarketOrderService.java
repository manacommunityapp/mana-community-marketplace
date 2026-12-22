package com.manacommunity.api.marketplace.service;

import com.manacommunity.common.exception.ResourceNotFoundException;
import com.manacommunity.api.marketplace.dto.MarketHandoverPassDto;
import com.manacommunity.api.marketplace.dto.MarketOrderRequest;
import com.manacommunity.api.marketplace.dto.MarketOrderResponse;
import com.manacommunity.api.marketplace.entity.MarketListing;
import com.manacommunity.api.marketplace.entity.MarketOrder;
import com.manacommunity.api.marketplace.entity.MarketOrderItem;
import com.manacommunity.api.marketplace.repository.MarketListingRepository;
import com.manacommunity.api.marketplace.repository.MarketOrderItemRepository;
import com.manacommunity.api.marketplace.repository.MarketOrderRepository;
import com.manacommunity.common.model.Community;
import com.manacommunity.common.user.model.AppUser;
import com.manacommunity.common.user.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.manacommunity.common.enums.AuditAction;
import com.manacommunity.common.enums.AuditModule;
import com.manacommunity.common.event.DomainEventMessage;
import com.manacommunity.common.outbox.DomainEventOutboxService;
import com.manacommunity.common.security.AuditService;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MarketOrderService {

    private final MarketOrderRepository orderRepository;
    private final MarketOrderItemRepository orderItemRepository;
    private final MarketListingRepository listingRepository;
    private final AppUserRepository userRepository;
    private final MarketHandoverSecurityService handoverSecurityService;
    private final MarketInventoryEngine inventoryEngine;
    private final MarketplaceSettlementService settlementService;

    @Autowired(required = false)
    private DomainEventOutboxService outboxService;

    @Autowired(required = false)
    private AuditService auditService;

    public void setOutboxService(DomainEventOutboxService outboxService) {
        this.outboxService = outboxService;
    }

    public void setAuditService(AuditService auditService) {
        this.auditService = auditService;
    }

    public Page<MarketOrderResponse> getMyPurchases(Long buyerId, Pageable pageable) {
        return orderRepository.findByBuyerId(buyerId, pageable).map(this::toResponse);
    }

    public Page<MarketOrderResponse> getMySales(Long sellerId, Pageable pageable) {
        return orderRepository.findBySellerId(sellerId, pageable).map(this::toResponse);
    }

    public MarketOrderResponse getById(Long id, AppUser actor) {
        MarketOrder order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + id));
        assertOrderAccess(order, actor, false);
        return toResponse(order);
    }

    private static boolean hasAdminAuthority(AppUser actor) {
        if (actor == null || actor.getRole() == null) return false;
        String r = actor.getRole().toUpperCase();
        return "SUPER_ADMIN".equals(r) || "ADMIN".equals(r) || "COMMUNITY_ADMIN".equals(r);
    }

    private static boolean isSuperAdmin(AppUser actor) {
        return actor != null && "SUPER_ADMIN".equalsIgnoreCase(actor.getRole());
    }

    private static void assertOrderAccess(MarketOrder order, AppUser actor, boolean forStatusMutation) {
        if (actor == null) {
            throw new com.manacommunity.common.exception.UnauthorizedActionException("Authentication required");
        }
        if (isSuperAdmin(actor)) return;

        Long actorCommunityId = actor.getCommunity() != null ? actor.getCommunity().getId() : null;
        Long orderCommunityId = order.getCommunity() != null ? order.getCommunity().getId() : null;
        if (actorCommunityId == null || !actorCommunityId.equals(orderCommunityId)) {
            throw new com.manacommunity.common.exception.UnauthorizedActionException(
                    "Access denied: order belongs to another community");
        }
        boolean isBuyer = order.getBuyer() != null && order.getBuyer().getId().equals(actor.getId());
        boolean isSeller = order.getSeller() != null && order.getSeller().getId().equals(actor.getId());
        if (!isBuyer && !isSeller && !hasAdminAuthority(actor)) {
            throw new com.manacommunity.common.exception.UnauthorizedActionException(
                    "Access denied: you are not a participant in this order");
        }
    }

    @Transactional
    public MarketOrderResponse createOrder(MarketOrderRequest req, AppUser buyer, Community community) {
        AppUser seller = userRepository.findById(req.getSellerId())
                .orElseThrow(() -> new ResourceNotFoundException("Seller not found with id: " + req.getSellerId()));

        String orderNumber = "ORD-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMdd"))
                + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        BigDecimal subtotal = BigDecimal.ZERO;

        MarketOrder order = MarketOrder.builder()
                .orderNumber(orderNumber)
                .buyer(buyer)
                .seller(seller)
                .community(community)
                .status(MarketOrder.OrderStatus.CONFIRMED)
                .subtotalAmount(BigDecimal.ZERO)
                .discountAmount(req.getCouponCode() != null ? BigDecimal.valueOf(50) : BigDecimal.ZERO)
                .deliveryFee(req.getDeliveryFee() != null ? req.getDeliveryFee() : BigDecimal.ZERO)
                .totalAmount(req.getTotalAmount())
                .couponCode(req.getCouponCode())
                .paymentMethod(req.getPaymentMethod() != null ? req.getPaymentMethod() : MarketOrder.PaymentMethod.UPI)
                .paymentStatus(MarketOrder.PaymentStatus.PAID)
                .deliveryMode(req.getDeliveryMode() != null ? req.getDeliveryMode() : MarketOrder.DeliveryMode.DOORSTEP)
                .deliveryAddress(req.getDeliveryAddress())
                .notes(req.getNotes())
                .items(new ArrayList<>())
                .build();

        MarketOrder savedOrder = orderRepository.save(order);

        for (MarketOrderRequest.OrderItemRequest itemReq : req.getItems()) {
            MarketListing listing = listingRepository.findById(itemReq.getListingId())
                    .orElseThrow(() -> new ResourceNotFoundException("Listing not found with id: " + itemReq.getListingId()));

            // Reserve stock per item
            inventoryEngine.reserveStock(listing.getId(), buyer.getId(), itemReq.getQuantity(), orderNumber);

            BigDecimal total = itemReq.getUnitPrice().multiply(BigDecimal.valueOf(itemReq.getQuantity()));
            subtotal = subtotal.add(total);

            MarketOrderItem item = MarketOrderItem.builder()
                    .order(savedOrder)
                    .listing(listing)
                    .quantity(itemReq.getQuantity())
                    .unitPrice(itemReq.getUnitPrice())
                    .totalPrice(total)
                    .build();

            savedOrder.getItems().add(orderItemRepository.save(item));
        }

        savedOrder.setSubtotalAmount(subtotal);
        savedOrder = orderRepository.save(savedOrder);

        // Commit stock reservations upon order placement
        inventoryEngine.commitReservation(savedOrder.getOrderNumber());

        // Create settlement escrow entry
        settlementService.createSettlementEntry(
                savedOrder.getId(),
                savedOrder.getOrderNumber(),
                seller.getId(),
                savedOrder.getTotalAmount()
        );

        // Generate Security Gate Handover Pass
        MarketHandoverPassDto passDto = handoverSecurityService.generatePassForOrder(savedOrder);

        enqueueOrderEvent(
                "MARKETPLACE_ORDER_PLACED",
                savedOrder,
                seller.getId(),
                "New marketplace order " + savedOrder.getOrderNumber(),
                "Order placed for total amount " + savedOrder.getTotalAmount(),
                Map.of(
                        "orderId", savedOrder.getId(),
                        "orderNumber", savedOrder.getOrderNumber(),
                        "amount", savedOrder.getTotalAmount() != null ? savedOrder.getTotalAmount().toPlainString() : "0",
                        "buyerId", buyer.getId()
                )
        );

        MarketOrderResponse response = toResponse(savedOrder);
        response.setPass(passDto);
        return response;
    }

    @Transactional
    public MarketOrderResponse updateStatus(Long orderId, String statusStr, AppUser actor) {
        MarketOrder order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        assertOrderAccess(order, actor, true);

        MarketOrder.OrderStatus previousStatus = order.getStatus();
        MarketOrder.OrderStatus status = MarketOrder.OrderStatus.valueOf(statusStr.toUpperCase());
        if (!isSuperAdmin(actor) && !hasAdminAuthority(actor)) {
            boolean isSeller = order.getSeller() != null && order.getSeller().getId().equals(actor.getId());
            boolean isBuyer = order.getBuyer() != null && order.getBuyer().getId().equals(actor.getId());
            // Only the seller or admin may advance order fulfillment/escrow release; buyer may only cancel
            if (!isSeller && !(isBuyer && status == MarketOrder.OrderStatus.CANCELLED)) {
                throw new com.manacommunity.common.exception.UnauthorizedActionException(
                        "Only the seller or community admin may update order status to " + status);
            }
        }
        order.setStatus(status);

        if (status == MarketOrder.OrderStatus.DELIVERED || status == MarketOrder.OrderStatus.COMPLETED) {
            settlementService.releaseSettlementToSeller(order.getOrderNumber());
        } else if (status == MarketOrder.OrderStatus.CANCELLED) {
            inventoryEngine.releaseReservation(order.getOrderNumber());
        }

        MarketOrder saved = orderRepository.save(order);
        Long targetUserId = (saved.getBuyer() != null && saved.getBuyer().getId().equals(actor.getId()))
                ? (saved.getSeller() != null ? saved.getSeller().getId() : null)
                : (saved.getBuyer() != null ? saved.getBuyer().getId() : null);

        enqueueOrderEvent(
                "MARKETPLACE_ORDER_STATUS_CHANGED",
                saved,
                targetUserId,
                "Order " + saved.getOrderNumber() + " updated",
                "Your order " + saved.getOrderNumber() + " status is now " + status,
                Map.of(
                        "orderId", saved.getId(),
                        "orderNumber", saved.getOrderNumber(),
                        "previousStatus", previousStatus != null ? previousStatus.name() : "UNKNOWN",
                        "newStatus", status.name()
                )
        );
        if (auditService != null) {
            AuditAction action = status == MarketOrder.OrderStatus.CANCELLED
                    ? AuditAction.ORDER_CANCELLED
                    : AuditAction.ORDER_UPDATED;
            auditService.record(action, AuditModule.MARKETPLACE, "MarketOrder",
                    String.valueOf(saved.getId()),
                    previousStatus != null ? previousStatus.name() : null,
                    status.name());
        }

        return toResponse(saved);
    }

    private void enqueueOrderEvent(
            String eventType,
            MarketOrder order,
            Long targetUserId,
            String title,
            String message,
            Map<String, Object> metadata
    ) {
        if (outboxService == null || order == null) {
            return;
        }
        Long communityId = order.getCommunity() != null ? order.getCommunity().getId() : null;
        DomainEventMessage event = DomainEventMessage.create(
                eventType,
                communityId,
                targetUserId,
                "MARKET_ORDER",
                order.getId() != null ? String.valueOf(order.getId()) : order.getOrderNumber(),
                title,
                message,
                "mana-community-marketplace"
        );
        event.setActionUrl("/marketplace/orders/" + (order.getId() != null ? order.getId() : ""));
        event.setMetadata(metadata);
        outboxService.enqueue(event);
    }

    public MarketOrderResponse toResponse(MarketOrder o) {
        List<MarketOrderResponse.OrderItemResponse> itemResponses = o.getItems() != null
                ? o.getItems().stream().map(i -> {
            String img = (i.getListing().getImages() != null && !i.getListing().getImages().isEmpty())
                    ? i.getListing().getImages().get(0).getUrl() : null;
            return MarketOrderResponse.OrderItemResponse.builder()
                    .id(i.getId())
                    .listingId(i.getListing().getId())
                    .listingTitle(i.getListing().getTitle())
                    .listingCategory(i.getListing().getCategory())
                    .imageUrl(img)
                    .quantity(i.getQuantity())
                    .unitPrice(i.getUnitPrice())
                    .totalPrice(i.getTotalPrice())
                    .build();
        }).collect(Collectors.toList())
                : List.of();

        return MarketOrderResponse.builder()
                .id(o.getId())
                .orderNumber(o.getOrderNumber())
                .buyerId(o.getBuyer().getId())
                .buyerName(o.getBuyer().getFullName() != null ? o.getBuyer().getFullName() : o.getBuyer().getEmail())
                .sellerId(o.getSeller().getId())
                .sellerName(o.getSeller().getFullName() != null ? o.getSeller().getFullName() : o.getSeller().getEmail())
                .communityId(o.getCommunity() != null ? o.getCommunity().getId() : null)
                .status(o.getStatus())
                .subtotalAmount(o.getSubtotalAmount())
                .discountAmount(o.getDiscountAmount())
                .deliveryFee(o.getDeliveryFee())
                .totalAmount(o.getTotalAmount())
                .couponCode(o.getCouponCode())
                .paymentMethod(o.getPaymentMethod())
                .paymentStatus(o.getPaymentStatus())
                .deliveryMode(o.getDeliveryMode())
                .deliveryAddress(o.getDeliveryAddress())
                .notes(o.getNotes())
                .items(itemResponses)
                .pass(handoverSecurityService.toDto(o.getHandoverPass()))
                .createdAt(o.getCreatedAt())
                .updatedAt(o.getUpdatedAt())
                .build();
    }
}
