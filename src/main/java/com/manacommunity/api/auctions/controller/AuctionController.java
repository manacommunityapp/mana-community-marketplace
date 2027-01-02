package com.manacommunity.api.auctions.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resident marketplace routes are reserved until this module has persistent auction,
 * bid, and watchlist models. They deliberately fail closed instead of fabricating results.
 */
@RestController
@RequestMapping("/api/auctions")
public class AuctionController {

    @GetMapping
    public ResponseEntity<?> listAuctions(@RequestParam(required = false) Long communityId,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        throw unavailable();
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getAuction(@PathVariable Long id) { throw unavailable(); }

    @PostMapping
    public ResponseEntity<?> createAuction(@RequestBody(required = false) Object request) { throw unavailable(); }

    @GetMapping("/{auctionId}/bids")
    public ResponseEntity<?> getBids(@PathVariable Long auctionId,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "20") int size) { throw unavailable(); }

    @PostMapping("/{auctionId}/bids")
    public ResponseEntity<?> placeBid(@PathVariable Long auctionId,
                                      @RequestBody(required = false) Object request) { throw unavailable(); }

    @PostMapping("/{id}/watch")
    public ResponseEntity<?> watchAuction(@PathVariable Long id) { throw unavailable(); }

    @DeleteMapping("/{id}/watch")
    public ResponseEntity<?> unwatchAuction(@PathVariable Long id) { throw unavailable(); }

    @GetMapping("/my")
    public ResponseEntity<?> myAuctions(@RequestParam(required = false) Long userId,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) { throw unavailable(); }

    @GetMapping("/my-bids")
    public ResponseEntity<?> myBids(@RequestParam(required = false) Long userId,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) { throw unavailable(); }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED,
                "Resident auctions are unavailable because auction persistence and bid processing are not configured");
    }
}
