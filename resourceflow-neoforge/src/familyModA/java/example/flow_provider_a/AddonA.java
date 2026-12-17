package example.flow_provider_a;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.neoforge.RegisterResourceFamiliesEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod("flow_provider_a")
public final class AddonA {
    private record Pigment(int value) {}
    public AddonA(IEventBus bus) {
        bus.addListener((RegisterResourceFamiliesEvent event) -> event.register("mana",1,new ResourceCatalog.Codec<Pigment>() {
            public byte[] encode(Pigment p) { return new byte[]{(byte)p.value()}; }
            public Pigment decode(byte[] bytes) {
                if(bytes.length!=1) throw new IllegalArgumentException("not a pigment");
                return new Pigment(Byte.toUnsignedInt(bytes[0]));
            }
        }));
    }
}
