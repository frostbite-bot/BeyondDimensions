package com.wintercogs.beyonddimensions.integration.resourceflow;

import com.wintercogs.beyonddimensions.api.dimensionnet.DimensionsNet;
import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.logistics.LoadedPortDirectory;
import net.minecraft.server.level.ServerPlayer;
import java.util.Optional;

/** Server-only opt-in entry point. No default route, automatic start, client packet, or chunk lookup. */
public final class NetworkFlowRequests {
    private NetworkFlowRequests() {}
    /** The caller first selects a real server-owned network. Its ID is not sufficient authority. */
    public static Optional<NetworkFlowOrder> request(ServerPlayer player, DimensionsNet network,
            ResourceCatalog.Envelope resource, LoadedPortDirectory.Address source,
            LoadedPortDirectory.Address target, LoadedPortDirectory.Address recovery,long amount) {
        var server=player.serverLevel().getServer();
        if(!server.isSameThread())throw new IllegalStateException("server thread required");
        var actor=player.getUUID();
        return NetworkFlowOrder.open(actor,network.getId(),()->{
            if(!server.isSameThread())throw new IllegalStateException("server thread required");
            var current=server.getPlayerList().getPlayer(actor);
            return current==player && current.isAlive() && !current.isSpectator() && !network.deleted
                    && (network.isOwner(actor) || network.isManager(actor));
        },resource,source,target,recovery,amount);
    }
}
