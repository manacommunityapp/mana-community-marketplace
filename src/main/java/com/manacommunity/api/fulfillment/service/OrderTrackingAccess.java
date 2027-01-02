package com.manacommunity.api.fulfillment.service;

import com.manacommunity.api.marketplace.entity.MarketOrder;
import com.manacommunity.api.marketplace.repository.MarketOrderRepository;
import com.manacommunity.common.exception.ResourceNotFoundException;
import com.manacommunity.api.fulfillment.entity.DeliveryAssignment;
import com.manacommunity.api.fulfillment.entity.OrderFulfillmentEvent;
import com.manacommunity.api.fulfillment.repository.DeliveryAssignmentRepository;
import com.manacommunity.api.fulfillment.repository.OrderFulfillmentEventRepository;
import com.manacommunity.api.security.CommunityMembershipService;
import com.manacommunity.common.user.model.AppUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Who may see an order's tracking and who may change it.
 *
 * <p>The buyer, the seller, the assigned delivery person and the office of the order's society may see it.
 * The seller, the delivery person and the office may add progress; only the seller and the office may
 * choose who delivers.</p>
 */
@Service
@RequiredArgsConstructor
public class OrderTrackingAccess {

    private static final List<String> OFFICE_ROLES = List.of("SUPER_ADMIN", "ADMIN", "SOCIETY_ADMIN",
            "COMMUNITY_ADMIN", "ESTATE_MANAGER", "FACILITY_MANAGER");

    private final MarketOrderRepository orders;
    private final OrderFulfillmentEventRepository events;
    private final DeliveryAssignmentRepository deliveries;
    private final CommunityMembershipService membership;

    /** The part one user plays in one order, and the society the order belongs to. */
    public record Access(Long communityId, boolean buyer, boolean seller, boolean courier, boolean office) {

        public boolean canView() {
            return buyer || seller || courier || office;
        }

        public boolean canAddProgress() {
            return seller || courier || office;
        }

        public boolean canChooseDelivery() {
            return seller || office;
        }

        /** Recorded against progress, so it is worked out here and not taken from the caller. */
        public String role() {
            if (courier) return "DELIVERY_PARTNER";
            if (seller) return "SELLER";
            return office ? "OFFICE" : "BUYER";
        }
    }

    @Transactional(readOnly = true)
    public Access of(AppUser user, String orderId) {
        Optional<MarketOrder> order = orders.findByOrderNumber(orderId);
        Long communityId = order.map(o -> o.getCommunity() == null ? null : o.getCommunity().getId())
                .orElseGet(() -> firstRecordedCommunity(orderId));
        boolean buyer = order.map(o -> is(o.getBuyer(), user)).orElse(false);
        boolean seller = order.map(o -> is(o.getSeller(), user)).orElse(false);
        boolean courier = deliveries.findTopByOrderIdOrderByCreatedAtDesc(orderId)
                .map(DeliveryAssignment::getDeliveryPersonId)
                .map(id -> id.equals(user.getId()))
                .orElse(false);
        // An order nothing is known about yet can only be started by the user's own society office.
        if (communityId == null && order.isEmpty() && user.getCommunity() != null) {
            communityId = user.getCommunity().getId();
        }
        boolean office = communityId != null
                && OFFICE_ROLES.stream().anyMatch(user::hasRole)
                && membership.isUserAuthorizedForCommunity(user.getId(), communityId);
        return new Access(communityId, buyer, seller, courier, office);
    }

    public Access requireView(AppUser user, String orderId) {
        return require(of(user, orderId), Access::canView);
    }

    public Access requireProgress(AppUser user, String orderId) {
        return require(of(user, orderId), Access::canAddProgress);
    }

    public Access requireDeliveryChoice(AppUser user, String orderId) {
        return require(of(user, orderId), Access::canChooseDelivery);
    }

    /** Refuses as "not found", so that an order's number tells an outsider nothing. */
    private static Access require(Access access, java.util.function.Predicate<Access> allowed) {
        if (!allowed.test(access)) {
            throw new ResourceNotFoundException("Order not found");
        }
        return access;
    }

    private Long firstRecordedCommunity(String orderId) {
        return events.findByOrderIdOrderByOccurredAtAsc(orderId).stream()
                .map(OrderFulfillmentEvent::getCommunityId)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static boolean is(AppUser party, AppUser user) {
        return party != null && party.getId() != null && party.getId().equals(user.getId());
    }
}
