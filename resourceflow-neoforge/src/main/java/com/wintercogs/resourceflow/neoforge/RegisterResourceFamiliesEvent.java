package com.wintercogs.resourceflow.neoforge;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import net.neoforged.bus.api.Event;
import net.neoforged.fml.event.IModBusEvent;

/** Delivered separately to each mod container. Paths are local to the receiving mod's namespace. */
public final class RegisterResourceFamiliesEvent extends Event implements IModBusEvent {
    private final ResourceCatalog.Registrar registrar;
    RegisterResourceFamiliesEvent(ResourceCatalog.Registrar registrar) { this.registrar=registrar; }

    /** May be used only during this event. No namespace or container is supplied by an addon. */
    public <T> void register(String path, int schema, ResourceCatalog.Codec<T> codec) {
        registrar.add(path,schema,codec);
    }
}
