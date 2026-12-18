package com.mlops.pipeline;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Role;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.security.ApiKeyAuthenticationFilter;
import com.mlops.pipeline.util.StorageSafetyUtil;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SecurityAndSafetyTests {

    @Test
    void blocksMediaAndExecutableExtensions() {
        assertTrue(StorageSafetyUtil.isBlockedMediaOrExecutable("photo.png"));
        assertTrue(StorageSafetyUtil.isBlockedMediaOrExecutable("VIDEO.MP4"));
        assertTrue(StorageSafetyUtil.isBlockedMediaOrExecutable("script.sh"));
        assertFalse(StorageSafetyUtil.isBlockedMediaOrExecutable("data.csv"));
        assertFalse(StorageSafetyUtil.isBlockedMediaOrExecutable("records.parquet"));
        assertFalse(StorageSafetyUtil.isBlockedMediaOrExecutable("notes.ipynb"));
    }

    @Test
    void blocksPngAndMp4MagicBytes() {
        byte[] pngHeader = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
        byte[] mp4Header = new byte[]{0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        byte[] csvHeader = "col1,col2,label\n1,2,a\n".getBytes();
        assertTrue(StorageSafetyUtil.hasBlockedMediaMagicBytes(pngHeader));
        assertTrue(StorageSafetyUtil.hasBlockedMediaMagicBytes(mp4Header));
        assertFalse(StorageSafetyUtil.hasBlockedMediaMagicBytes(csvHeader));
    }

    @Test
    void preventsPathTraversal() {
        Path base = Path.of(System.getProperty("java.io.tmpdir"), "mlops-test-base");
        assertThrows(IllegalArgumentException.class,
                () -> StorageSafetyUtil.safeResolve(base, "..", "escape.csv"));
        Path valid = StorageSafetyUtil.safeResolve(base, "1", "2", "dataset.csv");
        assertTrue(valid.startsWith(base.toAbsolutePath().normalize()));
    }

    @Test
    void sanitizesFilenames() {
        assertEquals("iris_data.csv", StorageSafetyUtil.sanitizeFilename("../../dir/iris data.csv"));
    }

    @Test
    void constantTimeWebhookSecretComparison() {
        assertTrue(StorageSafetyUtil.constantTimeEquals("secret-123", "secret-123"));
        assertFalse(StorageSafetyUtil.constantTimeEquals("secret-123", "secret-124"));
        assertFalse(StorageSafetyUtil.constantTimeEquals("secret-123", null));
    }

    @Test
    void enforcesTenantIsolationAndRbac() {
        AccessGuard guard = new AccessGuard(null);
        AppUser alice = AppUser.builder().id(1L).username("alice").role(Role.ROLE_USER).build();
        AppUser bob = AppUser.builder().id(2L).username("bob").role(Role.ROLE_USER).build();
        AppUser reviewer = AppUser.builder().id(3L).username("rev").role(Role.ROLE_REVIEWER).build();
        AppUser admin = AppUser.builder().id(4L).username("admin").role(Role.ROLE_ADMIN).build();

        // Owner allowed on own resource, denied on other's
        assertDoesNotThrow(() -> guard.assertOwnerOrAdmin(alice, 1L, "dataset"));
        assertThrows(AccessDeniedException.class, () -> guard.assertOwnerOrAdmin(alice, bob.getId(), "dataset"));

        // Reviewer can inspect (assertOwnerReviewerOrAdmin) but not mutate as owner
        assertDoesNotThrow(() -> guard.assertOwnerReviewerOrAdmin(reviewer, bob.getId(), "model"));
        assertThrows(AccessDeniedException.class, () -> guard.assertOwnerOrAdmin(reviewer, bob.getId(), "dataset"));

        // Admin allowed
        assertDoesNotThrow(() -> guard.assertOwnerOrAdmin(admin, bob.getId(), "dataset"));
    }

    @Test
    void apiKeySha256IsDeterministicAndDifferentForDistinctKeys() {
        String h1 = ApiKeyAuthenticationFilter.sha256Hex("mlops_key_one");
        String h2 = ApiKeyAuthenticationFilter.sha256Hex("mlops_key_two");
        assertEquals(64, h1.length());
        assertEquals(h1, ApiKeyAuthenticationFilter.sha256Hex("mlops_key_one"));
        assertNotEquals(h1, h2);
    }
}
