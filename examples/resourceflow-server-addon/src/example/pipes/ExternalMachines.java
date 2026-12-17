package example.pipes;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.identity.ResourceCatalog.*;
import com.wintercogs.resourceflow.logistics.LoadedPortDirectory.*;
import com.wintercogs.resourceflow.logistics.LoadedPortDirectory;
import com.wintercogs.resourceflow.storage.LocalResourceStore;
import java.util.List;

/**
 * Addon-side logic: no BeyondDimensions, Minecraft or loader import. An actual mod calls
 * publish when its own machines load and closes the leases on unload. This sample uses
 * memory-only stores, so it deliberately does not issue durable identity tokens.
 */
public final class ExternalMachines implements AutoCloseable {
    public static final Envelope SOLUTE=new Envelope("examplepipes:solute",1,new byte[]{3});
    private final LocalResourceStore<Key> inlet = new LocalResourceStore<>(100,4);
    private final LocalResourceStore<Key> outlet = new LocalResourceStore<>(100,4);
    private final LocalResourceStore<Key> recovery = new LocalResourceStore<>(100,4);
    private final Key key;
    private final List<Lease> leases;
    public final Address source,sink,back;
    public static void define(ResourceCatalog.Registrar myFamilies) {
        myFamilies.add("solute",1,new ResourceCatalog.Codec<Integer>() {
            public byte[] encode(Integer grade) {
                if(grade<1 || grade>5)throw new IllegalArgumentException("grade");
                return new byte[]{grade.byteValue()};
            }
            public Integer decode(byte[] bytes) {
                if(bytes.length!=1)throw new IllegalArgumentException("grade length");
                return Byte.toUnsignedInt(bytes[0]);
            }
        });
    }
    public ExternalMachines(ResourceCatalog.Key validatedKey,LoadedPortDirectory.Publisher publisher,String allowedPrincipal) {
        if(!SOLUTE.equals(validatedKey.envelope()))throw new IllegalArgumentException("key");
        key=validatedKey;
        source=publisher.address("reactor","out");sink=publisher.address("tank","in");back=publisher.address("buffer","return");
        // A real addon checks ownership from its live server-side ACL for every action.
        leases=List.of(
            publisher.loaded("reactor","out",new Owner("examplepipes:stock","source"),inlet,
                    (actor,op)->allowedPrincipal.equals(actor)&&op==Action.WITHDRAW),
            publisher.loaded("tank","in",new Owner("examplepipes:stock","destination"),outlet,
                    (actor,op)->allowedPrincipal.equals(actor)&&op==Action.DELIVER),
            publisher.loaded("buffer","return",new Owner("examplepipes:stock","recovery"),recovery,
                    (actor,op)->allowedPrincipal.equals(actor)&&op==Action.RECOVER));
        inlet.insert(key,12,false);
    }
    public long remaining(){return inlet.amountOf(key);}
    public long received(){return outlet.amountOf(key);}
    public long recovered(){return recovery.amountOf(key);}
    @Override public void close(){leases.forEach(Lease::close);}
}
