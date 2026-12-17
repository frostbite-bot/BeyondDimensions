package com.wintercogs.resourceflow.neoforge;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;

/** Optional 1.21.1 binding. The storage and logistics libraries do not initialize FML. */
@Mod("resourceflow")
public final class ResourceFlowMod {
    private static volatile ResourceCatalog frozen;
    public ResourceFlowMod(IEventBus bus) {
        bus.addListener((FMLLoadCompleteEvent event) -> event.enqueueWork(ResourceFlowMod::assembleCatalog));
    }
    private static void assembleCatalog() {
        var builder=new ResourceCatalog.Builder();
        ModList.get().forEachModInOrder(container -> builder.provider(container.getModId(), scoped ->
                container.acceptEvent(new RegisterResourceFamiliesEvent(scoped))));
        frozen=builder.build();
    }
    /** Available after mod loading finishes. This is a catalog of identities, not an authorization oracle. */
    public static ResourceCatalog catalog() {
        var result=frozen;
        if(result==null) throw new IllegalStateException("ResourceFlow catalog is not ready before load completion");
        return result;
    }
}
