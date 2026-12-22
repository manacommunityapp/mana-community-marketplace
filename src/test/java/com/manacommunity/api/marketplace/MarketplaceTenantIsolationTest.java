package com.manacommunity.api.marketplace;

import com.manacommunity.api.marketplace.dto.MarketDisputeRequest;
import com.manacommunity.api.marketplace.dto.MarketReportRequest;
import com.manacommunity.api.marketplace.entity.*;
import com.manacommunity.api.marketplace.repository.*;
import com.manacommunity.api.marketplace.service.*;
import com.manacommunity.common.exception.UnauthorizedActionException;
import com.manacommunity.common.event.DomainEventMessage;
import com.manacommunity.common.model.Community;
import com.manacommunity.common.outbox.DomainEventOutboxEntity;
import com.manacommunity.common.outbox.DomainEventOutboxService;
import com.manacommunity.common.user.model.AppUser;
import com.manacommunity.common.user.repository.AppUserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MarketplaceTenantIsolationTest {

    @Mock MarketOrderRepository orderRepo;
    @Mock MarketOrderItemRepository orderItemRepo;
    @Mock MarketListingRepository listingRepo;
    @Mock MarketListingImageRepository imageRepo;
    @Mock AppUserRepository userRepo;
    @Mock MarketHandoverSecurityService handoverService;
    @Mock MarketInventoryEngine inventoryEngine;
    @Mock MarketplaceSettlementService settlementService;
    @Mock MarketDisputeRepository disputeRepo;
    @Mock MarketReportRepository reportRepo;

    private AppUser userInCommunity(long userId, long communityId, String role) {
        return AppUser.builder()
                .id(userId)
                .role(role)
                .community(Community.builder().id(communityId).name("C" + communityId).type("APARTMENT").active(true).build())
                .build();
    }

    @Test
    void orderLookupAndStatusMutationEnforceCommunityAndParticipantChecks() {
        MarketOrderService svc = new MarketOrderService(
                orderRepo, orderItemRepo, listingRepo, userRepo, handoverService, inventoryEngine, settlementService);

        AppUser buyer = userInCommunity(10L, 1L, "MEMBER");
        AppUser seller = userInCommunity(20L, 1L, "VENDOR");
        AppUser otherCommunityUser = userInCommunity(30L, 2L, "MEMBER");
        AppUser sameCommunityBystander = userInCommunity(40L, 1L, "MEMBER");

        MarketOrder order = MarketOrder.builder()
                .id(100L)
                .orderNumber("ORD-100")
                .buyer(buyer)
                .seller(seller)
                .community(buyer.getCommunity())
                .build();
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        // Cross-community read rejected
        assertThatThrownBy(() -> svc.getById(100L, otherCommunityUser))
                .isInstanceOf(UnauthorizedActionException.class);
        // Same-community bystander read rejected
        assertThatThrownBy(() -> svc.getById(100L, sameCommunityBystander))
                .isInstanceOf(UnauthorizedActionException.class);
        // Buyer cannot mark DELIVERED (which releases escrow)
        assertThatThrownBy(() -> svc.updateStatus(100L, "DELIVERED", buyer))
                .isInstanceOf(UnauthorizedActionException.class);
    }

    @Test
    void listingDisputeAndModerationRejectCrossCommunityAdmin() {
        AppUser adminC1 = userInCommunity(1L, 1L, "COMMUNITY_ADMIN");
        Community c2 = Community.builder().id(2L).name("C2").type("APARTMENT").active(true).build();

        MarketListing listing = MarketListing.builder().id(5L).community(c2).seller(userInCommunity(9L, 2L, "MEMBER")).build();
        when(listingRepo.findById(5L)).thenReturn(Optional.of(listing));
        MarketListingService listingSvc = new MarketListingService(listingRepo, imageRepo);
        assertThatThrownBy(() -> listingSvc.getById(5L, adminC1)).isInstanceOf(UnauthorizedActionException.class);
        assertThatThrownBy(() -> listingSvc.adminDelete(5L, adminC1)).isInstanceOf(UnauthorizedActionException.class);

        MarketDispute dispute = MarketDispute.builder().id(6L).community(c2).build();
        when(disputeRepo.findById(6L)).thenReturn(Optional.of(dispute));
        MarketDisputeService disputeSvc = new MarketDisputeService(disputeRepo, orderRepo);
        MarketDisputeRequest.ResolveRequest resolveReq = new MarketDisputeRequest.ResolveRequest();
        resolveReq.setStatus(MarketDispute.DisputeStatus.RESOLVED);
        assertThatThrownBy(() -> disputeSvc.resolveDispute(6L, resolveReq, adminC1))
                .isInstanceOf(UnauthorizedActionException.class);

        MarketReport report = MarketReport.builder().id(7L).community(c2).build();
        when(reportRepo.findById(7L)).thenReturn(Optional.of(report));
        MarketModerationService modSvc = new MarketModerationService(reportRepo, listingRepo);
        MarketReportRequest.Moderate modReq = new MarketReportRequest.Moderate();
        modReq.setStatus(MarketReport.ReportStatus.ACTION_TAKEN);
        assertThatThrownBy(() -> modSvc.moderateReport(7L, modReq, adminC1))
                .isInstanceOf(UnauthorizedActionException.class);
    }

    @Test
    void sellerOrderStatusUpdateEnqueuesOutboxEvent(@Mock DomainEventOutboxService outboxService) {
        MarketOrderService svc = new MarketOrderService(
                orderRepo, orderItemRepo, listingRepo, userRepo, handoverService, inventoryEngine, settlementService);
        svc.setOutboxService(outboxService);

        AppUser buyer = userInCommunity(10L, 1L, "MEMBER");
        AppUser seller = userInCommunity(20L, 1L, "VENDOR");
        MarketOrder order = MarketOrder.builder()
                .id(101L)
                .orderNumber("ORD-101")
                .buyer(buyer)
                .seller(seller)
                .community(buyer.getCommunity())
                .status(MarketOrder.OrderStatus.CONFIRMED)
                .build();

        when(orderRepo.findById(101L)).thenReturn(Optional.of(order));
        when(orderRepo.save(any(MarketOrder.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxService.enqueue(any(DomainEventMessage.class))).thenReturn(DomainEventOutboxEntity.builder().build());

        svc.updateStatus(101L, "SHIPPED", seller);

        ArgumentCaptor<DomainEventMessage> captor = ArgumentCaptor.forClass(DomainEventMessage.class);
        verify(outboxService).enqueue(captor.capture());
        assertThat(captor.getValue().getEventType()).isEqualTo("MARKETPLACE_ORDER_STATUS_CHANGED");
        assertThat(captor.getValue().getCommunityId()).isEqualTo(1L);
        assertThat(captor.getValue().getTargetUserId()).isEqualTo(10L);
        assertThat(captor.getValue().getMetadata()).containsEntry("newStatus", "SHIPPED");
    }
}
