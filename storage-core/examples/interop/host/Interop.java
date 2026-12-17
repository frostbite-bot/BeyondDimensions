package example.host;
import addon.a.ProviderA;
import addon.b.ConsumerB;
import com.wintercogs.resourceflow.identity.ResourceCatalog;
import static com.wintercogs.resourceflow.identity.ResourceCatalog.*;
import java.util.Arrays;

public final class Interop {
    private static final Codec<byte[]> BYTES = new Codec<>() {
        public byte[] decode(byte[] v) { return v; }
        public byte[] encode(byte[] v) { return v; }
    };
    public static void main(String[] args) throws java.io.IOException {
        Envelope wire;
        try (var in=new java.io.DataInputStream(java.nio.file.Files.newInputStream(java.nio.file.Path.of(args[0])))) {
            String family=in.readUTF(); int schema=in.readInt(), n=in.readInt();
            if(n<0 || n>4096) throw new java.io.IOException("example payload limit");
            byte[] bytes=new byte[n]; in.readFully(bytes); wire=new Envelope(family,schema,bytes);
        }
        check(wire.equals(ProviderA.sample()));
        var before=new Builder().build();
        var missing=(Unavailable)before.inspect(wire);
        check(missing.reason()==Missing.PROVIDER && missing.saved().equals(wire));
        byte[] copy=missing.saved().bytes(); copy[0]=99;
        check(!Arrays.equals(copy,missing.saved().bytes()));
        // The host binds the mod's known namespace. The registrar cannot supply it itself.
        var b=new Builder();
        b.provider("a",ProviderA::register);
        b.provider("c",r -> r.add("mana",1,BYTES));
        try { b.provider("evil",r -> r.add("a:mana",1,BYTES)); throw new AssertionError(); }
        catch(IllegalArgumentException expected) {}
        try { b.provider("a",r -> { r.add("must_not_leak",1,BYTES); r.add("mana",2,BYTES); }); throw new AssertionError(); }
        catch(IllegalArgumentException expected) {}
        try { b.provider("b",r -> b.provider("a", x -> x.add("nested",1,BYTES))); throw new AssertionError(); }
        catch(IllegalStateException expected) {}
        var c=b.build();
        check(c.inspect(new Envelope("a:nested",1,new byte[0])) instanceof Unavailable);
        check(c.inspect(new Envelope("a:must_not_leak",1,new byte[]{0})) instanceof Unavailable);
        check(c.inspect(new Envelope("a:mana",1,new byte[]{0})) instanceof Malformed);
        check(c.inspect(new Envelope("bad.id",1,new byte[]{0})) instanceof Malformed);
        check(((Unavailable)c.inspect(new Envelope("a:mana",2,wire.bytes()))).reason()==Missing.SCHEMA);
        var first=(Known)c.inspect(missing.saved());
        var other=(Known)c.inspect(new Envelope("c:mana",1,wire.bytes()));
        check(!first.key().equals(other.key()));
        var second = (Known)c.inspect(new Envelope("a:mana",1,new byte[]{0,0,0,40}));
        check(!first.key().equals(second.key()));
        ConsumerB.transfer(c, first.saved());
        System.out.println("PASS immutable key interoperability, absent/reinstalled provider, namespace, duplicate, version and malformed guards");
    }
    private static void check(boolean value) { if(!value) throw new AssertionError(); }
}
