package com.mlops.pipeline.util;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;

public final class StorageSafetyUtil {

    private static final Set<String> BLOCKED_MEDIA_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".bmp", ".webp", ".svg", ".ico", ".tiff", ".tif", ".heic",
            ".mp4", ".mov", ".avi", ".mkv", ".wmv", ".flv", ".webm", ".m4v", ".3gp",
            ".mp3", ".wav", ".ogg", ".flac", ".aac",
            ".exe", ".dll", ".so", ".dylib", ".sh", ".bat", ".cmd", ".ps1", ".js", ".jar", ".zip", ".tar", ".gz"
    );

    public static final Set<String> ALLOWED_DATASET_EXTENSIONS = Set.of(
            ".csv", ".tsv", ".xlsx", ".xls", ".parquet",
            ".json", ".jsonl",
            ".txt", ".md",
            ".ipynb"
    );

    public static final Set<String> ALLOWED_BYOM_EXTENSIONS = Set.of(
            ".onnx", ".joblib", ".pkl"
    );

    private StorageSafetyUtil() {}

    public static String sanitizeFilename(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new IllegalArgumentException("Filename cannot be empty");
        }
        String base = Paths.get(originalFilename.replace('\\', '/')).getFileName().toString();
        String cleaned = base.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (cleaned.isBlank() || cleaned.equals(".") || cleaned.equals("..")) {
            throw new IllegalArgumentException("Invalid filename");
        }
        return cleaned;
    }

    public static String getExtensionLower(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot).toLowerCase();
    }

    public static boolean isBlockedMediaOrExecutable(String filename) {
        return BLOCKED_MEDIA_EXTENSIONS.contains(getExtensionLower(filename));
    }

    public static Path safeResolve(Path baseDir, String... segments) {
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path resolved = normalizedBase;
        for (String seg : segments) {
            resolved = resolved.resolve(seg);
        }
        resolved = resolved.normalize();
        if (!resolved.startsWith(normalizedBase)) {
            throw new IllegalArgumentException("Unsafe storage path detected");
        }
        return resolved;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    public static boolean hasBlockedMediaMagicBytes(byte[] data) {
        if (data == null || data.length < 12) return false;
        // PNG
        if ((data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47) return true;
        // JPEG
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) return true;
        // GIF
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8') return true;
        // BMP
        if (data[0] == 'B' && data[1] == 'M') return true;
        // RIFF (WEBP / AVI / WAV)
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F') return true;
        // MP4 / MOV ('ftyp' at offset 4)
        if (data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') return true;
        // Matroska / WebM
        if ((data[0] & 0xFF) == 0x1A && (data[1] & 0xFF) == 0x45 && (data[2] & 0xFF) == 0xDF && (data[3] & 0xFF) == 0xA3) return true;
        return false;
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                b.getBytes(java.nio.charset.StandardCharsets.UTF_8)
        );
    }
}
