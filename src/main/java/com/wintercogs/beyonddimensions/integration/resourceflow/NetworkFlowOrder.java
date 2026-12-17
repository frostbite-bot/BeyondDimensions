package com.wintercogs.beyonddimensions.integration.resourceflow;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.logistics.LoadedPortDirectory;
import com.wintercogs.resourceflow.logistics.TransferJob;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Explicit, server-created BD order; merely registering a port does not start a transfer. */
public final class NetworkFlowOrder {
    private final TransferJob job;
    private final BooleanSupplier mayDispatch;
    private NetworkFlowOrder(TransferJob job, BooleanSupplier mayDispatch) {
        this.job=job;this.mayDispatch=mayDispatch;
    }
    /** Trusted host integration only. Never construct the network, UUID or gate from a client packet. */
    static Optional<NetworkFlowOrder> open(UUID player, int network, BooleanSupplier trustedGate,
                                           ResourceCatalog.Envelope key, LoadedPortDirectory.Address source,
                                           LoadedPortDirectory.Address target,LoadedPortDirectory.Address recover,long max) {
        if(network<0 || !Objects.requireNonNull(trustedGate).getAsBoolean())return Optional.empty();
        var actor=principal(network,player);
        return Optional.of(new NetworkFlowOrder(TransferJob.request(actor,key,source,target,recover,max),trustedGate));
    }
    /** Principal format is namespaced to BD; the participant's ACL must independently grant it. */
    public static String principal(int network,UUID player) {
        if(network<0)throw new IllegalArgumentException("network");
        return "beyonddimensions:network/"+network+"/player/"+Objects.requireNonNull(player);
    }
    /** Revocation stops the outgoing order. Returns require the pre-bound independent recovery ACL. */
    public TransferJob.Outcome advance(ResourceCatalog catalog,LoadedPortDirectory live) {
        if(!mayDispatch.getAsBoolean())job.cancel();
        return job.advance(catalog,live);
    }
    public TransferJob.Snapshot snapshot(){return job.snapshot();}
    public void cancel(){job.cancel();}
}
