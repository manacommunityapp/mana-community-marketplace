package com.manacommunity.api.service;

import com.manacommunity.common.model.Role;
import com.manacommunity.api.user.service.LoggedInUserService;

import static com.manacommunity.api.constants.PermissionConstants.*;
import com.manacommunity.common.user.model.AppUser;
import com.manacommunity.common.repository.RolePermissionRepository;
import com.manacommunity.common.user.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Set;

/**
 * PermissionCheckService — Centralized programmatic permission checking.
 * Queries the database on every call to verify the user's permissions.
 * SUPER_ADMIN bypasses all checks.
 */
@Service
@RequiredArgsConstructor
public class PermissionCheckService {

    private final RolePermissionRepository rolePermissionRepository;
    private final LoggedInUserService loggedInUserService;

    /**
     * Check if the user has ANY of the required permissions.
     * SUPER_ADMIN always returns true.
     */
    public boolean hasAnyPermission(UserPrincipal principal, String... requiredPermissions) {
        AppUser user = loggedInUserService.resolve(principal);
        if (user.hasRole(ROLE_SUPER_ADMIN)) {
            return true;
        }
        Set<String> userPerms = rolePermissionRepository.effectivePermissionKeys(user);
        return Arrays.stream(requiredPermissions).anyMatch(userPerms::contains);
    }

    /**
     * Same as hasAnyPermission but throws AccessDeniedException if check fails.
     */
    public void requireAnyPermission(UserPrincipal principal, String... requiredPermissions) {
        if (!hasAnyPermission(principal, requiredPermissions)) {
            throw new AccessDeniedException("Insufficient permissions. Required any of: "
                    + String.join(", ", requiredPermissions));
        }
    }

    /**
     * Check if the user has ALL of the required permissions.
     */
    public boolean hasAllPermissions(UserPrincipal principal, String... requiredPermissions) {
        AppUser user = loggedInUserService.resolve(principal);
        if (user.hasRole(ROLE_SUPER_ADMIN)) {
            return true;
        }
        Set<String> userPerms = rolePermissionRepository.effectivePermissionKeys(user);
        return Arrays.stream(requiredPermissions).allMatch(userPerms::contains);
    }
}
