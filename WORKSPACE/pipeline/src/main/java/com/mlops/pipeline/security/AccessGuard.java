package com.mlops.pipeline.security;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Role;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AccessGuard {

    private final AppUserRepository userRepository;

    public AppUser requireUser(Authentication auth) {
        if (auth == null || auth.getName() == null) {
            throw new AccessDeniedException("Authentication required");
        }
        return userRepository.findByUsername(auth.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + auth.getName()));
    }

    public AppUser requireUserByUsername(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));
    }

    public boolean isAdmin(AppUser user) {
        return user.getRole() == Role.ROLE_ADMIN;
    }

    public boolean isReviewerOrAdmin(AppUser user) {
        return user.getRole() == Role.ROLE_REVIEWER || user.getRole() == Role.ROLE_ADMIN;
    }

    public void assertOwnerOrAdmin(AppUser actor, Long ownerId, String resourceLabel) {
        if (!isAdmin(actor) && (ownerId == null || !ownerId.equals(actor.getId()))) {
            throw new AccessDeniedException("You do not have access to this " + resourceLabel);
        }
    }

    public void assertOwnerReviewerOrAdmin(AppUser actor, Long ownerId, String resourceLabel) {
        if (!isReviewerOrAdmin(actor) && (ownerId == null || !ownerId.equals(actor.getId()))) {
            throw new AccessDeniedException("You do not have access to this " + resourceLabel);
        }
    }
}
