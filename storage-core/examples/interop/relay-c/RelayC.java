package addon.c;
import com.wintercogs.resourceflow.identity.ResourceCatalog.*;
import java.io.*;
import java.nio.file.*;

/** A save/load relay, compiled and launched without addon A. No unknown key is made spendable. */
public final class RelayC {
    public static void main(String[] args) throws IOException {
        try(var in = new DataInputStream(Files.newInputStream(Path.of(args[0])));
            var out = new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
            String path=in.readUTF(); int schema=in.readInt(), n=in.readInt();
            if(n<0 || n>4096) throw new IOException("example payload limit");
            byte[] payload=new byte[n]; in.readFully(payload);
            if(in.read()!=-1) throw new IOException("unexpected data");
            var opaque=(Unavailable)new Builder().build().inspect(new Envelope(path,schema,payload));
            if(opaque.reason()!=Missing.PROVIDER) throw new AssertionError();
            var e=opaque.saved();
            out.writeUTF(e.family()); out.writeInt(e.schema()); out.writeInt(e.bytes().length); out.write(e.bytes());
        }
    }
}
