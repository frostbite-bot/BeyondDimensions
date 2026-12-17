package com.wintercogs.resourceflow.identity;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Optional interchange above the stock's K. Only a host gets the Builder. Give each provider
 * a scoped Registrar, using a namespace established by the host (e.g. the mod loader), never
 * a namespace claimed by the provider. A consumer only receives the built immutable catalog.
 */
public final class ResourceCatalog
{
    private static final Pattern NS = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9_./-]+");

    /** Immutable exact saved data. The outer byte-stream reader is responsible for size limits. */
    public static final class Envelope
    {
        private final String family;
        private final int schema;
        private final byte[] bytes;
        private final int hash;

        public Envelope(String family, int schema, byte[] bytes)
        {
            this.family = Objects.requireNonNull(family);
            this.schema = schema;
            this.bytes = bytes.clone();
            this.hash = 31 * (31 * family.hashCode() + schema) + Arrays.hashCode(this.bytes);
        }
        public String family() { return family; }
        public int schema() { return schema; }
        public byte[] bytes() { return bytes.clone(); }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other)
        {
            return other instanceof Envelope e && e.schema == schema && e.family.equals(family) && Arrays.equals(bytes, e.bytes);
        }
    }

    /** Only successfully validated canonical envelopes become active keys. No provider class in the value. */
    public static final class Key
    {
        private final Envelope envelope;
        private Key(Envelope envelope) { this.envelope = envelope; }
        public Envelope envelope() { return envelope; }
        @Override public int hashCode() { return envelope.hashCode(); }
        @Override public boolean equals(Object other) { return other instanceof Key k && k.envelope.equals(envelope); }
    }

    public sealed interface Resolution permits Known, Unavailable, Malformed, ProviderFailure { Envelope saved(); }
    public record Known(Key key) implements Resolution { public Envelope saved() { return key.envelope; } }
    public enum Missing { PROVIDER, SCHEMA }
    public record Unavailable(Envelope saved, Missing reason) implements Resolution {}
    public record Malformed(Envelope saved) implements Resolution {}

    public record ProviderFailure(Envelope saved, RuntimeException cause) implements Resolution {}

    /** A version denotes one deterministic encoding of an exact identity, excluding quantity.
     * Reject invalid input with IllegalArgumentException. The host can diagnose unexpected
     * codec failures without discarding the data or admitting a spendable key. */
    public interface Codec<T>
    {
        byte[] encode(T nativeIdentity);
        T decode(byte[] payload);
    }
    public interface Registrar
    {
        /** Local path only; no provider can register a second namespace with this object. */
        <T> void add(String path, int schema, Codec<T> codec);
    }
    private record Descriptor<T>(int schema, Codec<T> codec)
    {
        boolean accepts(Envelope envelope)
        {
            // Do not hand the provider the bytes owned by the equality key.
            T decoded = Objects.requireNonNull(codec.decode(envelope.bytes()));
            return Arrays.equals(envelope.bytes, Objects.requireNonNull(codec.encode(decoded)));
        }
    }
    public static final class Builder
    {
        private final Map<String,Descriptor<?>> families = new HashMap<>();
        private boolean registering;
        public void provider(String trustedNamespace, Consumer<Registrar> setup)
        {
            if (registering) throw new IllegalStateException("nested provider registration");
            if (!NS.matcher(trustedNamespace).matches()) throw new IllegalArgumentException("invalid namespace");
            var staged = new HashMap<String,Descriptor<?>>();
            class Scope implements Registrar {
                boolean open = true;
                public <T> void add(String path, int version, Codec<T> codec) {
                    if (!open) throw new IllegalStateException("registration ended");
                    if (!PATH.matcher(path).matches() || version < 1) throw new IllegalArgumentException("invalid path or schema");
                    String id = trustedNamespace + ":" + path;
                    if (families.containsKey(id) || staged.putIfAbsent(id,new Descriptor<>(version,Objects.requireNonNull(codec)))!=null)
                        throw new IllegalArgumentException("duplicate family: " + id);
                }
            }
            var scope = new Scope();
            registering = true;
            try { setup.accept(scope); families.putAll(staged); }
            finally { scope.open = false; registering = false; }
        }
        public ResourceCatalog build() { return new ResourceCatalog(Map.copyOf(families)); }
    }
    private final Map<String,Descriptor<?>> families;
    private ResourceCatalog(Map<String,Descriptor<?>> families) { this.families=families; }

    /** Unknown provider or schema remains opaque and may become usable after its provider returns. */
    public Resolution inspect(Envelope value)
    {
        Objects.requireNonNull(value);
        int separator=value.family.indexOf(':');
        if (separator<=0 || !NS.matcher(value.family.substring(0,separator)).matches() ||
                !PATH.matcher(value.family.substring(separator+1)).matches() || value.schema<1)
            return new Malformed(value);
        var entry=families.get(value.family);
        if (entry==null) return new Unavailable(value,Missing.PROVIDER);
        if (entry.schema!=value.schema) return new Unavailable(value,Missing.SCHEMA);
        try { return entry.accepts(value) ? new Known(new Key(value)) : new Malformed(value); }
        catch (IllegalArgumentException | java.nio.BufferUnderflowException invalidPayload) { return new Malformed(value); }
        catch (RuntimeException providerBug) { return new ProviderFailure(value,providerBug); }
    }
}
