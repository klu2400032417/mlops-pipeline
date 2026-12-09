package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.AuthRequest;
import com.mlops.pipeline.dto.AuthResponse;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Role;
import com.mlops.pipeline.exception.DuplicateResourceException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.AppUserRepository;
import com.mlops.pipeline.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final AuditService auditService;

    public AuthResponse register(AuthRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw new DuplicateResourceException("Username already exists: " + request.username());
        }

        // First user becomes ADMIN; subsequent users default to ENGINEER
        Role assignedRole = userRepository.count() == 0 ? Role.ROLE_ADMIN : Role.ROLE_ENGINEER;

        AppUser user = AppUser.builder()
                .username(request.username())
                .password(passwordEncoder.encode(request.password()))
                .role(assignedRole)
                .build();

        userRepository.save(user);
        auditService.log(user.getUsername(), "USER_REGISTERED", String.valueOf(user.getId()), "Role: " + assignedRole);

        String token = jwtService.generateToken(user.getUsername(), user.getRole().name());
        return new AuthResponse(token, user.getUsername(), user.getRole().name());
    }

    public AuthResponse login(AuthRequest request) {
        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.username(), request.password())
        );

        AppUser user = userRepository.findByUsername(request.username())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + request.username()));

        String token = jwtService.generateToken(user.getUsername(), user.getRole().name());
        return new AuthResponse(token, user.getUsername(), user.getRole().name());
    }
}