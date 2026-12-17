package addon.b;
import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.storage.LocalResourceStore;

public final class ConsumerB {
    // No import, signature, reflective reference or dependency on addon A.
    public static void transfer(ResourceCatalog catalog, ResourceCatalog.Envelope wire) {
        var x = ((ResourceCatalog.Known)catalog.inspect(wire)).key();
        var same = ((ResourceCatalog.Known)catalog.inspect(
                new ResourceCatalog.Envelope(wire.family(),wire.schema(),wire.bytes()))).key();
        var output = new LocalResourceStore<ResourceCatalog.Key>(100,1);
        if (output.insert(x,19,false)!=19 || output.extract(same,12,false)!=12 || output.amountOf(x)!=7)
            throw new AssertionError("equal exact identities must address the same stock");
    }
}
