package com.gamagerecruiters.marketplace.modules.completion.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;

import io.github.cdimascio.dotenv.Dotenv;

/**
 * PR #89 F5 – the real {@link CloudinaryCompletionPhotoStorage} against a real Cloudinary account (manual check, never
 * part of the normal test run). Uses generated, non-sensitive images under {@code completion/live-test-<uuid>/} and
 * deletes them at the end. Credentials come from the environment or {@code backend/.env}
 * (CLOUDINARY_CLOUD_NAME / _API_KEY / _API_SECRET) and are never printed.
 *
 * <p>Run (PowerShell, from backend/):
 * {@code $env:COMPLETION_PHOTO_LIVE_TEST="true"; mvn test "-Dtest=CloudinaryCompletionPhotoStorageLiveTest"}
 *
 * <p>For each of JPEG, PNG and WEBP: upload works; the asset's delivery type is {@code authenticated}; plain
 * (unsigned) links cannot fetch it; a valid signed link returns the image; an expired signed link does not; the
 * delete removes the asset.
 */
@Tag("live")
@EnabledIfEnvironmentVariable(named = "COMPLETION_PHOTO_LIVE_TEST", matches = "true")
class CloudinaryCompletionPhotoStorageLiveTest {

    /** 1x1 lossless WEBP (ImageIO cannot write WEBP). */
    private static final byte[] WEBP_1X1 = Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @ParameterizedTest(name = "{0}")
    @EnumSource(CompletionPhotoType.class)
    @DisplayName("Real Cloudinary: private upload, unsigned blocked, signed works, expired blocked, delete")
    void realStorage(CompletionPhotoType type) throws Exception {
        Cloudinary cloudinary = cloudinary();
        CloudinaryCompletionPhotoStorage storage = new CloudinaryCompletionPhotoStorage(cloudinary);
        assertTrue(storage.isAvailable(), "Cloudinary credentials are missing (env or backend/.env)");

        byte[] content = image(type);
        assertEquals(type, CompletionPhotoType.detect(content).orElseThrow());
        String publicId = "completion/live-test-" + UUID.randomUUID() + "/" + UUID.randomUUID();
        try {
            // 1. Upload
            CompletionPhotoStorage.StoredPhoto stored = storage.store(publicId, content, type);
            assertEquals(publicId, stored.publicId());
            log(type, "uploaded", publicId + " (" + content.length + " bytes, format " + stored.format() + ")");

            // 2. Stored as an authenticated (private) asset
            Map<?, ?> resource = cloudinary.api().resource(publicId,
                    ObjectUtils.asMap("type", "authenticated", "resource_type", "image"));
            assertEquals("authenticated", resource.get("type"));
            log(type, "delivery type", String.valueOf(resource.get("type")));

            // 3. Unsigned links cannot fetch it
            String publicLink = cloudinary.url().secure(true).resourceType("image").type("upload")
                    .format(stored.format()).generate(publicId);
            String unsignedAuthenticated = cloudinary.url().secure(true).resourceType("image").type("authenticated")
                    .format(stored.format()).generate(publicId);
            int publicStatus = status(publicLink);
            int unsignedStatus = status(unsignedAuthenticated);
            log(type, "unsigned 'upload' link", "HTTP " + publicStatus);
            log(type, "unsigned 'authenticated' link", "HTTP " + unsignedStatus);
            assertNotEquals(200, publicStatus);
            assertNotEquals(200, unsignedStatus);

            // 4. A valid signed link returns the image
            HttpResponse<byte[]> signed = get(storage.signedUrl(publicId, stored.format(),
                    Instant.now().plus(Duration.ofMinutes(10))));
            String contentType = signed.headers().firstValue("content-type").orElse("");
            log(type, "signed link (valid 10 min)", "HTTP " + signed.statusCode() + ", " + contentType
                    + ", " + signed.body().length + " bytes");
            assertEquals(200, signed.statusCode());
            assertTrue(contentType.startsWith("image/") || contentType.startsWith("application/octet-stream"),
                    "unexpected content type " + contentType);
            assertTrue(signed.body().length > 0);

            // 5. An expired signed link does not
            int expiredStatus = status(storage.signedUrl(publicId, stored.format(), Instant.now().minusSeconds(60)));
            log(type, "expired signed link", "HTTP " + expiredStatus);
            assertNotEquals(200, expiredStatus);
        } finally {
            // 6. Clean up: delete, then confirm the asset is gone
            storage.delete(publicId);
            assertThrows(Exception.class, () -> cloudinary.api().resource(publicId,
                    ObjectUtils.asMap("type", "authenticated", "resource_type", "image")));
            log(type, "deleted", publicId);
        }
        assertFalse(publicId.isBlank());
    }

    private static Cloudinary cloudinary() {
        Map<String, String> config = new HashMap<>();
        config.put("cloud_name", value("CLOUDINARY_CLOUD_NAME"));
        config.put("api_key", value("CLOUDINARY_API_KEY"));
        config.put("api_secret", value("CLOUDINARY_API_SECRET"));
        config.put("secure", "true");
        return new Cloudinary(config);
    }

    private static String value(String key) {
        String env = System.getenv(key);
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        String local = Dotenv.configure().ignoreIfMissing().ignoreIfMalformed().load().get(key);
        if (local != null && !local.isBlank()) {
            return local.trim();
        }
        String fromRoot = Dotenv.configure().directory("backend").ignoreIfMissing().ignoreIfMalformed().load().get(key);
        return fromRoot == null ? "" : fromRoot.trim();
    }

    /** A small generated test image (a coloured square), never a real photo. */
    private static byte[] image(CompletionPhotoType type) throws Exception {
        if (type == CompletionPhotoType.WEBP) {
            return WEBP_1X1;
        }
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(new Color(37, 99, 235));
        graphics.fillRect(0, 0, 64, 64);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, type == CompletionPhotoType.PNG ? "png" : "jpg", out));
        return out.toByteArray();
    }

    private static HttpResponse<byte[]> get(String url) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static int status(String url) throws Exception {
        return get(url).statusCode();
    }

    private static void log(CompletionPhotoType type, String step, String result) {
        System.out.println("[F5 live] " + type + " | " + step + " | " + result);
    }
}
