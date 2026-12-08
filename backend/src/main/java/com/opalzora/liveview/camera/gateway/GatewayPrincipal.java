package com.opalzora.liveview.camera.gateway;

import java.util.UUID;

/** The authenticated site gateway of a machine request. It can only ever act on its own cameras. */
public record GatewayPrincipal(UUID gatewayId, UUID siteId, String name) {}
