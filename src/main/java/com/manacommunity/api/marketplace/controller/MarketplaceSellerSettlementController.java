package com.manacommunity.api.marketplace.controller;

import com.manacommunity.api.constants.PermissionConstants;
import com.manacommunity.api.marketplace.entity.MarketplaceSettlementRecord;
import com.manacommunity.api.marketplace.repository.MarketplaceSettlementRepository;
import com.manacommunity.common.user.model.AppUser;
import com.manacommunity.common.user.security.UserPrincipal;
import com.manacommunity.api.user.service.LoggedInUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/marketplace/settlements")
@RequiredArgsConstructor
public class MarketplaceSellerSettlementController {

    private final MarketplaceSettlementRepository settlementRepository;
    private final LoggedInUserService loggedInUserService;

    public record SellerSettlementSummary(
            Long id,
            String reference,
            String orderNumber,
            BigDecimal grossAmount,
            BigDecimal platformFee,
            BigDecimal taxDeduction,
            BigDecimal netPayoutAmount,
            String payoutMode,
            String payoutReference,
            String status,
            LocalDateTime createdAt,
            LocalDateTime settledAt) {
        static SellerSettlementSummary from(MarketplaceSettlementRecord item) {
            return new SellerSettlementSummary(item.getId(), item.getSettlementReference(),
                    item.getOrderNumber(), item.getGrossAmount(), item.getPlatformFee(),
                    item.getTaxDeduction(), item.getNetPayoutAmount(),
                    item.getPayoutMode() != null ? item.getPayoutMode().name() : null,
                    item.getPayoutReference(), item.getStatus() != null ? item.getStatus().name() : null,
                    item.getCreatedAt(), item.getSettledAt());
        }
    }

    @GetMapping("/mine")
    @PreAuthorize("hasAuthority('" + PermissionConstants.VIEW_COMMERCE_SETTLEMENTS + "')")
    public Page<SellerSettlementSummary> getMySettlements(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @AuthenticationPrincipal UserPrincipal principal) {
        AppUser user = loggedInUserService.resolve(principal);
        if (user.getCommunity() == null || user.getCommunity().getId() == null) {
            throw new AccessDeniedException("Select an authorised community before viewing settlements");
        }
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return settlementRepository.findBySellerIdAndCommunityId(user.getId(), user.getCommunity().getId(), pageable)
                .map(SellerSettlementSummary::from);
    }
}
