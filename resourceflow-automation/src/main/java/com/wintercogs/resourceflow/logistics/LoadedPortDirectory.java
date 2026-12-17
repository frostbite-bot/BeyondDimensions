package com.wintercogs.resourceflow.logistics;

import com.wintercogs.resourceflow.identity.ResourceCatalog.Key;
import com.wintercogs.resourceflow.storage.ExactResourcePort;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;

/**
 * Server-thread confined. The host gives each addon its scoped Publisher; it does not give clients
 * the Directory or a Publisher. Bind/unbind when a port loads, changes owner/face, or unloads.
 * Lookups are map reads: there is deliberately no facility to ask the game to load a chunk.
 * Code running in the same JVM is trusted to uphold the declared capability contracts.
 */
public final class LoadedPortDirectory {
    public enum Action { WITHDRAW, DELIVER, RECOVER }
    public record Address(String provider, String location, String face) {
        public Address { Objects.requireNonNull(provider); Objects.requireNonNull(location); Objects.requireNonNull(face); }
    }
    /** A host-established cross-provider accounting identity or null when that cannot be proved. */
    public record Owner(String domain, String id) {
        public Owner { nonblank(domain); nonblank(id); }
    }
    /** Durable only if the authoritative provider can prove all three fields across a restart;
     * replacing the backing inventory must issue a new incarnation. This is not a client option. */
    public record Stamp(Owner owner, String protocol, String incarnation, boolean durable) {
        public Stamp { nonblank(protocol); nonblank(incarnation); if(durable) Objects.requireNonNull(owner); }
    }
    private static void nonblank(String id) { if(Objects.requireNonNull(id).isBlank()) throw new IllegalArgumentException("empty identity"); }
    public interface Lease extends AutoCloseable { @Override void close(); }
    enum Status { READY, UNLOADED, PROVIDER_UNAVAILABLE, DENIED }
    record Resolution(Status status, Binding live) {}
    record Binding(Stamp stamp, ExactResourcePort<Key> port, BiPredicate<String,Action> authorize) {}
    private static final Pattern NS=Pattern.compile("[a-z0-9_.-]+"), PATH=Pattern.compile("[a-z0-9_./-]+");
    private final Map<String,Publisher> providers = new HashMap<>();
    private final Map<Address,Binding> live = new HashMap<>();

    /** Host-only; establish the namespace from the mod loader, never a client packet or saved job. */
    public Publisher register(String hostNamespace, String providerPath) {
        if (!NS.matcher(hostNamespace).matches() || !PATH.matcher(providerPath).matches()) throw new IllegalArgumentException("provider id");
        String id=hostNamespace+":"+providerPath;
        var p=new Publisher(id);
        if(providers.putIfAbsent(id,p)!=null) throw new IllegalArgumentException("duplicate provider " + id);
        return p;
    }
    public final class Publisher {
        private final String id;
        private Publisher(String id) { this.id=id; }
        public Address address(String loc,String face) { return new Address(id,loc,face); }
        public Lease loaded(String loc,String face,Owner owner,ExactResourcePort<Key> port,BiPredicate<String,Action> authorize) {
            return put(loc,face,new Stamp(owner,"session",UUID.randomUUID().toString(),false),port,authorize);
        }
        public Lease loadedDurable(String loc,String face,Owner owner,String protocol,String inventoryIncarnation,
                                  ExactResourcePort<Key> port,BiPredicate<String,Action> authorize) {
            Objects.requireNonNull(owner);
            return put(loc,face,new Stamp(owner,protocol,inventoryIncarnation,true),port,authorize);
        }
        private Lease put(String loc,String face,Stamp stamp,ExactResourcePort<Key> port,BiPredicate<String,Action> authorize) {
            Address a=address(loc,face);var entry=new Binding(stamp,Objects.requireNonNull(port),Objects.requireNonNull(authorize));
            live.put(a,entry);
            // Closing the old lease cannot unregister a later replacement at the same address.
            return () -> { if(live.get(a)==entry) live.remove(a); };
        }
    }
    Resolution resolve(String actor,Address address,Action action) {
        if(!providers.containsKey(address.provider))return new Resolution(Status.PROVIDER_UNAVAILABLE,null);
        Binding b=live.get(address);
        if(b==null)return new Resolution(Status.UNLOADED,null);
        if(!b.authorize.test(actor,action))return new Resolution(Status.DENIED,null);
        return new Resolution(Status.READY,b);
    }
}
