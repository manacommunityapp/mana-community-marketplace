package com.manacommunity.api.retail.service;

import com.manacommunity.common.exception.UnauthorizedActionException;
import com.manacommunity.common.model.Community;
import com.manacommunity.api.retail.dto.RetailOrderDto;
import com.manacommunity.api.retail.engine.PosCheckoutEngine;
import com.manacommunity.api.retail.entity.RetailOrder;
import com.manacommunity.api.retail.entity.RetailOrderLine;
import com.manacommunity.api.retail.repository.RetailOrderRepository;
import com.manacommunity.api.retail.repository.RetailProductRepository;
import com.manacommunity.api.security.AuditAction;
import com.manacommunity.api.security.AuditModule;
import com.manacommunity.api.security.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class RetailOrderService {

    private final RetailOrderRepository orderRepository;
    private final RetailProductRepository productRepository;
    private final SupplierService supplierService;
    private final CustomerService customerService;
    private final AuditService auditService;
    private final PosCheckoutEngine checkoutEngine = new PosCheckoutEngine();

    @Transactional(readOnly = true)
    public List<RetailOrderDto> getOrders(Long communityId, String type) {
        List<RetailOrder> orders;
        if (type != null && !type.isBlank()) {
            var orderType = RetailOrder.OrderType.valueOf(type.toUpperCase());
            orders = orderRepository.findByCommunityIdAndOrderTypeOrderByOrderDateDesc(communityId, orderType);
        } else {
            orders = orderRepository.findByCommunityIdOrderByOrderDateDesc(communityId);
        }
        return orders.stream().map(this::toDto).toList();
    }

    @Transactional
    public RetailOrderDto createOrder(RetailOrderDto dto, Community community) {
        var orderType = RetailOrder.OrderType.valueOf(dto.getType().toUpperCase());
        if (orderType == RetailOrder.OrderType.PURCHASE && dto.getPartyId() == null) {
            throw new IllegalArgumentException("Supplier is required for purchase orders");
        }

        long count = orderRepository.countByCommunityIdAndOrderType(community.getId(), orderType);
        String prefix = orderType == RetailOrder.OrderType.PURCHASE ? "PO" : "SO";
        long seq = count + 1;
        String code = prefix + seq;
        while (orderRepository.existsByCode(code)) {
            seq++;
            code = prefix + seq;
        }

        RetailOrder order = RetailOrder.builder()
                .code(code)
                .orderType(orderType)
                .partyId(dto.getPartyId())
                .orderDate(LocalDate.parse(dto.getOrderDate()))
                .status(RetailOrder.OrderStatus.valueOf(dto.getStatus().toUpperCase()))
                .paymentMethod(dto.getPaymentMethod())
                .paymentStatus(dto.getPaymentStatus())
                .discountPercent(dto.getDiscountPercent())
                .taxRatePercent(dto.getTaxRatePercent())
                .tenderedAmount(dto.getTenderedAmount())
                .notes(dto.getNotes())
                .community(community)
                .build();

        if (dto.getItems() != null) {
            for (var lineDto : dto.getItems()) {
                RetailOrderLine line = RetailOrderLine.builder()
                        .order(order)
                        .productId(lineDto.getProductId())
                        .qty(lineDto.getQty())
                        .unitPrice(lineDto.getUnitPrice())
                        .build();
                order.getLines().add(line);
            }
        }

        applyFinancialTotals(order);
        order = orderRepository.save(order);
        updateProductCounters(order);
        auditService.record(AuditAction.RETAIL_ORDER_CREATED, AuditModule.RETAIL,
                "RetailOrder", String.valueOf(order.getId()));
        return toDto(order);
    }

    @Transactional
    public RetailOrderDto updateOrder(Long id, RetailOrderDto dto, Long callerCommunityId) {
        RetailOrder order = orderRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + id));
        // IDOR protection: caller must belong to the same community as the order
        if (order.getCommunity() == null || !order.getCommunity().getId().equals(callerCommunityId)) {
            throw new UnauthorizedActionException("Order does not belong to your community");
        }

        var oldStatus = order.getStatus();
        order.setPartyId(dto.getPartyId());
        order.setOrderDate(LocalDate.parse(dto.getOrderDate()));
        order.setStatus(RetailOrder.OrderStatus.valueOf(dto.getStatus().toUpperCase()));
        if (dto.getPaymentMethod() != null) order.setPaymentMethod(dto.getPaymentMethod());
        if (dto.getPaymentStatus() != null) order.setPaymentStatus(dto.getPaymentStatus());
        if (dto.getDiscountPercent() != null) order.setDiscountPercent(dto.getDiscountPercent());
        if (dto.getTaxRatePercent() != null) order.setTaxRatePercent(dto.getTaxRatePercent());
        if (dto.getTenderedAmount() != null) order.setTenderedAmount(dto.getTenderedAmount());
        if (dto.getNotes() != null) order.setNotes(dto.getNotes());

        order.getLines().clear();
        if (dto.getItems() != null) {
            for (var lineDto : dto.getItems()) {
                RetailOrderLine line = RetailOrderLine.builder()
                        .order(order)
                        .productId(lineDto.getProductId())
                        .qty(lineDto.getQty())
                        .unitPrice(lineDto.getUnitPrice())
                        .build();
                order.getLines().add(line);
            }
        }

        applyFinancialTotals(order);
        order = orderRepository.save(order);

        if (oldStatus != RetailOrder.OrderStatus.FULFILLED
                && order.getStatus() == RetailOrder.OrderStatus.FULFILLED) {
            updateProductCounters(order);
        }

        auditService.record(AuditAction.RETAIL_ORDER_UPDATED, AuditModule.RETAIL,
                "RetailOrder", String.valueOf(id));
        return toDto(order);
    }

    private void applyFinancialTotals(RetailOrder order) {
        List<PosCheckoutEngine.PosLineItem> posItems = order.getLines().stream()
                .map(line -> new PosCheckoutEngine.PosLineItem(
                        line.getProductId(),
                        null,
                        line.getQty() != null ? line.getQty() : 0,
                        line.getUnitPrice() != null ? line.getUnitPrice() : BigDecimal.ZERO,
                        order.getDiscountPercent(),
                        order.getTaxRatePercent()))
                .toList();
        PosCheckoutEngine.PosBillSummary summary = checkoutEngine.computeBillSummary(posItems);
        order.setSubtotal(summary.subtotal());
        order.setDiscountAmount(summary.totalDiscount());
        order.setTaxAmount(summary.totalTax());
        order.setNetPayable(summary.netPayable());
        if (order.getTenderedAmount() != null && summary.netPayable().compareTo(BigDecimal.ZERO) > 0) {
            order.setChangeAmount(checkoutEngine.calculateTenderChange(summary.netPayable(), order.getTenderedAmount()));
        }
        if (order.getPaymentStatus() == null) {
            if ("KHATA".equalsIgnoreCase(order.getPaymentMethod()) || order.getStatus() == RetailOrder.OrderStatus.PENDING) {
                order.setPaymentStatus("PENDING");
            } else if (order.getStatus() == RetailOrder.OrderStatus.FULFILLED) {
                order.setPaymentStatus("PAID");
            }
        }
    }

    @Transactional
    public void deleteOrder(Long id, Long callerCommunityId) {
        RetailOrder order = orderRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + id));
        // IDOR protection: caller must belong to the same community as the order
        if (order.getCommunity() == null || !order.getCommunity().getId().equals(callerCommunityId)) {
            throw new UnauthorizedActionException("Order does not belong to your community");
        }
        auditService.record(AuditAction.RETAIL_ORDER_DELETED, AuditModule.RETAIL,
                "RetailOrder", String.valueOf(id));
        orderRepository.deleteById(id);
    }

    private void updateProductCounters(RetailOrder order) {
        if (order.getStatus() != RetailOrder.OrderStatus.FULFILLED) return;

        for (var line : order.getLines()) {
            productRepository.findById(line.getProductId()).ifPresent(product -> {
                if (order.getOrderType() == RetailOrder.OrderType.PURCHASE) {
                    product.setUnitsOrdered(product.getUnitsOrdered() + line.getQty());
                } else {
                    product.setUnitsSold(product.getUnitsSold() + line.getQty());
                }
                productRepository.save(product);
            });
        }
    }

    private RetailOrderDto toDto(RetailOrder order) {
        String partyName;
        if (order.getOrderType() == RetailOrder.OrderType.PURCHASE) {
            partyName = order.getPartyId() != null ? supplierService.getSupplierName(order.getPartyId()) : "Unknown";
        } else {
            partyName = order.getPartyId() != null ? customerService.getCustomerName(order.getPartyId()) : "Walk-in Customer";
        }

        BigDecimal total = BigDecimal.ZERO;
        var lineDtos = order.getLines().stream().map(line -> {
            String productName = productRepository.findById(line.getProductId())
                    .map(p -> p.getName()).orElse("Unknown");
            return RetailOrderDto.LineDto.builder()
                    .productId(line.getProductId())
                    .productName(productName)
                    .qty(line.getQty())
                    .unitPrice(line.getUnitPrice())
                    .build();
        }).toList();

        for (var l : lineDtos) {
            total = total.add(l.getUnitPrice().multiply(BigDecimal.valueOf(l.getQty())));
        }

        BigDecimal netTotal = order.getNetPayable() != null ? order.getNetPayable() : total;

        return RetailOrderDto.builder()
                .id(order.getId())
                .code(order.getCode())
                .type(order.getOrderType().name())
                .partyId(order.getPartyId())
                .partyName(partyName)
                .orderDate(order.getOrderDate().toString())
                .status(order.getStatus().name())
                .paymentMethod(order.getPaymentMethod())
                .paymentStatus(order.getPaymentStatus())
                .discountPercent(order.getDiscountPercent())
                .taxRatePercent(order.getTaxRatePercent())
                .subtotal(order.getSubtotal() != null ? order.getSubtotal() : total)
                .discountAmount(order.getDiscountAmount())
                .taxAmount(order.getTaxAmount())
                .tenderedAmount(order.getTenderedAmount())
                .changeAmount(order.getChangeAmount())
                .notes(order.getNotes())
                .items(lineDtos)
                .total(netTotal)
                .build();
    }
}
