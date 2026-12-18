package com.mlops.pipeline.security;

import com.mlops.pipeline.entity.ApiKey;
import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.repository.ApiKeyRepository;
import com.mlops.pipeline.repository.AppUserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

@Component
@RequiredArgsConstructor
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String ATTR_API_KEY_ID = "MLOPS_API_KEY_ID";
    public static final String ATTR_API_KEY_MODEL_ID = "MLOPS_API_KEY_MODEL_ID";
    public static final String ATTR_API_KEY_SCOPES = "MLOPS_API_KEY_SCOPES";

    private final ApiKeyRepository apiKeyRepository;
    private final AppUserRepository userRepository;

    public static String sha256Hex(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String rawKey = extractApiKey(request);
        if (rawKey == null || !rawKey.startsWith("mlops_")
                || SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        String hash = sha256Hex(rawKey);
        ApiKey key = apiKeyRepository.findByKeyHash(hash).orElse(null);
        if (key == null || Boolean.TRUE.equals(key.getRevoked())
                || (key.getExpiresAt() != null && key.getExpiresAt().isBefore(LocalDateTime.now()))) {
            filterChain.doFilter(request, response);
            return;
        }

        AppUser owner = userRepository.findById(key.getOwnerId()).orElse(null);
        if (owner == null || Boolean.FALSE.equals(owner.getActive())) {
            filterChain.doFilter(request, response);
            return;
        }

        key.setLastUsedAt(LocalDateTime.now());
        apiKeyRepository.save(key);

        request.setAttribute(ATTR_API_KEY_ID, key.getId());
        request.setAttribute(ATTR_API_KEY_MODEL_ID, key.getModelId());
        request.setAttribute(ATTR_API_KEY_SCOPES, key.getScopes());

        var authorities = List.of(
                new SimpleGrantedAuthority("SCOPE_API_KEY"),
                new SimpleGrantedAuthority(owner.getRole().name())
        );
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(owner.getUsername(), null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);

        filterChain.doFilter(request, response);
    }

    private String extractApiKey(HttpServletRequest request) {
        String xApiKey = request.getHeader("X-API-Key");
        if (xApiKey != null && !xApiKey.isBlank()) {
            return xApiKey.trim();
        }
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer mlops_")) {
            return authHeader.substring(7).trim();
        }
        return null;
    }
}
