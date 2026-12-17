package example.flow_consumer_b;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.neoforge.RegisterResourceFamiliesEvent;
import com.wintercogs.resourceflow.neoforge.ResourceFlowMod;
import com.wintercogs.resourceflow.storage.LocalResourceStore;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod("flow_consumer_b")
public final class AddonB {
    private static RegisterResourceFamiliesEvent expired;
    private static final ResourceCatalog.Codec<Byte> CODEC = new ResourceCatalog.Codec<>() {
        public byte[] encode(Byte n){return new byte[]{n};}
        public Byte decode(byte[] b){if(b.length!=1) throw new IllegalArgumentException();return b[0];}
    };
    public AddonB(IEventBus bus) {
        bus.addListener((RegisterResourceFamiliesEvent event) -> {
            try { event.register("flow_provider_a:mana",1,CODEC); throw new AssertionError("foreign namespace accepted"); }
            catch(IllegalArgumentException expected) { /* cannot claim another mod id */ }
            event.register("mana",1,CODEC);
            expired=event;
        });
    }
    private static void check(boolean condition){if(!condition)throw new AssertionError("catalog consumer acceptance failed");}
    /** Called by the server test after mod loading. There is intentionally no reference to A classes. */
    public static void verify(boolean providerPresent) {
        var catalog=ResourceFlowMod.catalog();
        var a=new ResourceCatalog.Envelope("flow_provider_a:mana",1,new byte[]{39});
        var b=new ResourceCatalog.Envelope("flow_consumer_b:mana",1,new byte[]{39});
        var matchingAmount=new LocalResourceStore<ResourceCatalog.Key>(Long.MAX_VALUE,4);
        var bKey=((ResourceCatalog.Known)catalog.inspect(b)).key();
        var resolution=catalog.inspect(a);
        if(providerPresent) {
            var key=((ResourceCatalog.Known)resolution).key();
            var another=((ResourceCatalog.Known)catalog.inspect(new ResourceCatalog.Envelope(a.family(),a.schema(),a.bytes()))).key();
            check(key.equals(another) && !key.equals(bKey));
            check(matchingAmount.insert(key,7_000_000_000L,false)==7_000_000_000L);
            check(matchingAmount.extract(another,6_000_000_000L,false)==6_000_000_000L && matchingAmount.amountOf(bKey)==0);
        } else {
            check(resolution instanceof ResourceCatalog.Unavailable missing &&
                    missing.reason()==ResourceCatalog.Missing.PROVIDER && missing.saved().equals(a));
        }
        try { expired.register("after",1,CODEC); throw new AssertionError("retained registrar still open"); }
        catch(IllegalStateException expected) { /* scope closed */ }
    }
}
