package com.manacommunity.api.security;
import com.manacommunity.common.user.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service @RequiredArgsConstructor
public class CommunityMembershipService {
    private final AppUserRepository userRepository;
    public boolean isUserAuthorizedForCommunity(Long userId, Long communityId) {
        if (userId == null || communityId == null) return false;
        return userRepository.findById(userId)
                .map(u -> u.getCommunity() != null && communityId.equals(u.getCommunity().getId()))
                .orElse(false);
    }
}