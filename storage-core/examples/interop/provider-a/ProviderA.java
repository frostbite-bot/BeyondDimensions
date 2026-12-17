package addon.a;
import com.wintercogs.resourceflow.identity.ResourceCatalog;
import java.nio.ByteBuffer;

/** Only this mod knows the native record. The B mod cannot link it. */
public final class ProviderA {
    private record ManaVariant(int pigment) {}
    private static final ResourceCatalog.Codec<ManaVariant> CODEC = new ResourceCatalog.Codec<>() {
        public byte[] encode(ManaVariant v) { return ByteBuffer.allocate(4).putInt(v.pigment()).array(); }
        public ManaVariant decode(byte[] payload) {
            if (payload.length != 4) throw new IllegalArgumentException("expected a pigment");
            int value = ByteBuffer.wrap(payload).getInt();
            if (value < 0) throw new IllegalArgumentException("negative pigment");
            return new ManaVariant(value);
        }
    };
    public static void main(String[] args) throws java.io.IOException {
        var e=sample();
        try (var out=new java.io.DataOutputStream(java.nio.file.Files.newOutputStream(java.nio.file.Path.of(args[0])))) {
            out.writeUTF(e.family()); out.writeInt(e.schema()); out.writeInt(e.bytes().length); out.write(e.bytes());
        }
    }
    public static void register(ResourceCatalog.Registrar scoped) { scoped.add("mana", 1, CODEC); }
    public static ResourceCatalog.Envelope sample() {
        return new ResourceCatalog.Envelope("a:mana", 1, CODEC.encode(new ManaVariant(39)));
    }
}
