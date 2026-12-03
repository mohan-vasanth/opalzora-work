package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.common.Text;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Request and response shapes of the admin camera, site and gateway APIs. None of them ever carries a stream address. */
public final class AdminCameraDtos {

    private AdminCameraDtos() {}

    static final String CONNECTION_PATTERN = "^(BROADBAND|4G|5G|UNKNOWN)$";
    static final String CODEC_PATTERN = "^(H264|H265|UNKNOWN)$";
    static final String IDENTIFIER_PATTERN = "^[A-Za-z0-9][A-Za-z0-9 ._-]{0,19}$";

    // ------------------------------------------------------------------ responses

    /** Booleans only: tells the screen what it may offer. */
    public record Settings(boolean streamingEnabled, boolean credentialStorageConfigured) {}

    public record Site(UUID id, String name, String location, String connectionType, boolean active,
                       int gatewayCount, int cameraCount, String createdAt) {}

    public record Gateway(UUID id, UUID siteId, String siteName, String name, String tunnelIp, String wgPublicKey, String status,
                          String lastSeenAt, String agentVersion, int cameraCount, String createdAt) {}

    public record SiteRef(UUID id, String name) {}

    public record GatewayRef(UUID id, String name, String status) {}

    /** Whether a stream is stored for the camera. Only presence, key version and time; never the address. */
    public record SourceInfo(boolean configured, Integer keyVersion, String updatedAt) {}

    /** Complete when a (non-revoked) gateway and every required stream source are in place; test sources need nothing. */
    public record Setup(boolean complete, List<String> missing) {}

    public record AdminCamera(
            UUID id, UUID projectId, String projectName, String customerName, String name, String identifier, int position,
            boolean active, boolean testSource, SiteRef site, GatewayRef gateway, String brand, String model, String codec,
            boolean mainEnabled, SourceInfo subSource, SourceInfo mainSource, Setup setup, String createdAt, String updatedAt) {}

    public record Page(List<AdminCamera> items, long total, int page, int size) {}

    public record SourceResult(String kind, boolean configured, Integer keyVersion, String updatedAt) {}

    public record TestCheck(String name, boolean ok, String message) {}

    /** A configuration check only: nothing is contacted. A live test arrives with the gateway phase. */
    public record TestResult(String mode, boolean ready, List<TestCheck> checks, String liveTest) {}

    // ------------------------------------------------------------------ requests

    public record SiteRequest(
            @NotBlank(message = "Enter the site name.") @Size(max = 80, message = "Use at most 80 characters.") String name,
            @Size(max = 200, message = "Use at most 200 characters.") String location,
            @NotNull(message = "Choose the connection type.")
            @Pattern(regexp = CONNECTION_PATTERN, message = "Choose BROADBAND, 4G, 5G or UNKNOWN.") String connectionType,
            Boolean active) {

        public SiteRequest {
            name = Text.cleanLine(name);
            location = location == null || location.isBlank() ? null : Text.cleanLine(location);
        }
    }

    public record GatewayRequest(
            @NotBlank(message = "Enter the gateway name.") @Size(max = 60, message = "Use at most 60 characters.") String name,
            @NotBlank(message = "Enter the tunnel address.") @Size(max = 45, message = "Use at most 45 characters.") String tunnelIp,
            @Size(max = 44, message = "A WireGuard public key has 44 characters.") String wgPublicKey) {

        public GatewayRequest {
            name = Text.cleanLine(name);
            tunnelIp = tunnelIp == null ? null : tunnelIp.strip();
            wgPublicKey = wgPublicKey == null || wgPublicKey.isBlank() ? null : wgPublicKey.strip();
        }
    }

    /** Create (new cameras start disabled) and full update share one shape. */
    public record CameraRequest(
            @NotBlank(message = "Enter the camera name.") @Size(max = 60, message = "Use at most 60 characters.") String name,
            @NotBlank(message = "Enter the camera identifier.")
            @Pattern(regexp = IDENTIFIER_PATTERN, message = "Use 1 to 20 letters, digits, spaces, dots, dashes or underscores.") String identifier,
            @Min(value = 1, message = "Use 1 to 99.") @Max(value = 99, message = "Use 1 to 99.") Integer position,
            UUID siteId,
            UUID gatewayId,
            @Size(max = 60, message = "Use at most 60 characters.") String brand,
            @Size(max = 80, message = "Use at most 80 characters.") String model,
            @Pattern(regexp = CODEC_PATTERN, message = "Choose H264, H265 or UNKNOWN.") String codec,
            Boolean mainEnabled,
            Boolean testSource) {

        public CameraRequest {
            name = Text.cleanLine(name);
            identifier = Text.cleanLine(identifier);
            brand = brand == null || brand.isBlank() ? null : Text.cleanLine(brand);
            model = model == null || model.isBlank() ? null : Text.cleanLine(model);
        }
    }

    public record StatusRequest(@NotNull(message = "Choose enabled or disabled.") Boolean active) {}

    public record ProjectMoveRequest(@NotNull(message = "Choose the project.") UUID projectId) {}

    /** The only place a stream address enters the system. It is sealed immediately and never echoed or logged. */
    public record SourceRequest(@NotNull(message = "Enter the camera stream address.") @Size(max = 2048, message = "The address is too long.") String rtspUrl) {
        @Override
        public String toString() {
            return "SourceRequest[rtspUrl=<redacted>]";
        }
    }

    // ------------------------------------------------------------------ setup rule (shared by reads, updates and enabling)

    public static Setup setupOf(boolean testSource, GatewayRef gateway, boolean subSet, boolean mainEnabled, boolean mainSet) {
        List<String> missing = new ArrayList<>();
        if (!testSource) {
            if (gateway == null || "REVOKED".equals(gateway.status())) missing.add("GATEWAY");
            if (!subSet) missing.add("SUB_SOURCE");
            if (mainEnabled && !mainSet) missing.add("MAIN_SOURCE");
        }
        return new Setup(missing.isEmpty(), List.copyOf(missing));
    }
}
