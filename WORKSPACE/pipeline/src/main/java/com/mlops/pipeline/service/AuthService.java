package com.mlops.pipeline.service;

import com.mlops.pipeline.dto.AuthRequest;
import com.mlops.pipeline.dto.AuthResponse;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Project;
import com.mlops.pipeline.entity.Role;
import com.mlops.pipeline.exception.DuplicateResourceException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.AppUserRepository;
import com.mlops.pipeline.repository.ProjectRepository;
import com.mlops.pipeline.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Pattern STRICT_EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final AppUserRepository userRepository;
    private final ProjectRepository projectRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final AuditService auditService;

    @Transactional
    public AuthResponse register(AuthRequest request) {
        String rawUsername = request.username().trim();
        String rawEmail = request.email() != null ? request.email().trim().toLowerCase() : null;

        // If user puts an '@' in username (e.g. '@kluniversity.in'), enforce strict full email format
        if (rawUsername.contains("@")) {
            if (!STRICT_EMAIL_PATTERN.matcher(rawUsername).matches()) {
                throw new IllegalArgumentException(
                        "Invalid email format '" + rawUsername + "'. Enter a full valid email like name@gmail.com or a plain username without '@'.");
            }
            if (rawEmail == null || rawEmail.isBlank()) {
                rawEmail = rawUsername.toLowerCase();
            }
            if (rawUsername.length() > 50) {
                rawUsername = rawUsername.substring(0, Math.min(50, rawUsername.indexOf('@')));
            }
        }

        if (rawEmail != null && !rawEmail.isBlank() && !STRICT_EMAIL_PATTERN.matcher(rawEmail).matches()) {
            throw new IllegalArgumentException(
                    "Invalid email address '" + rawEmail + "'. Example: student@gmail.com or user@kluniversity.in");
        }

        if (rawUsername.length() > 50) {
            throw new IllegalArgumentException("Username cannot exceed 50 characters.");
        }

        if (userRepository.existsByUsername(rawUsername)) {
            throw new DuplicateResourceException("Username already exists: " + rawUsername);
        }
        if (rawEmail != null && !rawEmail.isBlank() && userRepository.existsByEmailIgnoreCase(rawEmail)) {
            throw new DuplicateResourceException("Email already registered: " + rawEmail);
        }

        // First user becomes ADMIN to bootstrap platform; subsequent users default to ROLE_USER
        Role assignedRole = userRepository.count() == 0 ? Role.ROLE_ADMIN : Role.ROLE_USER;

        AppUser user = AppUser.builder()
                .username(rawUsername)
                .email(rawEmail != null && !rawEmail.isBlank() ? rawEmail : null)
                .password(passwordEncoder.encode(request.password()))
                .role(assignedRole)
                .active(true)
                .build();

        AppUser saved = userRepository.save(user);

        // Automatically create a Default Project for every new user
        projectRepository.save(Project.builder()
                .name("Default Project")
                .description("Your default workspace for datasets, training runs, and models")
                .owner(saved)
                .retentionDays(365)
                .build());

        auditService.log(saved.getUsername(), "USER_REGISTERED", String.valueOf(saved.getId()),
                "Role: " + assignedRole + (saved.getEmail() != null ? ", Email: " + saved.getEmail() : ""));

        String token = jwtService.generateToken(saved.getUsername(), saved.getRole().name());
        return new AuthResponse(token, saved.getUsername(), saved.getEmail(), saved.getRole().name());
    }

    public AuthResponse login(AuthRequest request) {
        String identifier = request.username().trim();
        // Allow login by either email address OR username
        AppUser matched = identifier.contains("@")
                ? userRepository.findByEmailIgnoreCase(identifier)
                        .or(() -> userRepository.findByUsername(identifier))
                        .orElseThrow(() -> new ResourceNotFoundException("No account found for: " + identifier))
                : userRepository.findByUsername(identifier)
                        .orElseThrow(() -> new ResourceNotFoundException("No account found for: " + identifier));

        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(matched.getUsername(), request.password())
        );

        auditService.log(matched.getUsername(), "USER_LOGIN", String.valueOf(matched.getId()), "JWT login successful");
        String token = jwtService.generateToken(matched.getUsername(), matched.getRole().name());
        return new AuthResponse(token, matched.getUsername(), matched.getEmail(), matched.getRole().name());
    }

    public AppUser getCurrentUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));
    }
}
