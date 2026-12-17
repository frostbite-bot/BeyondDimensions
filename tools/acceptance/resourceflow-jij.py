#!/usr/bin/env python3
"""Check the actual BD distributable, not the Gradle compile classpath. No unpack-on-disk."""
import io, json, sys, zipfile
from pathlib import PurePosixPath

def unique(values, msg):
    if len(set(values)) != len(values):
        raise ValueError("duplicate " + msg)

def verify(path):
    modules = {
        "storage": "com/wintercogs/resourceflow/storage/LocalResourceStore.class",
        "automation": "com/wintercogs/resourceflow/automation/PulseGraph.class",
        "loader": "com/wintercogs/resourceflow/neoforge/ResourceFlowMod.class",
        "logistics": "com/wintercogs/resourceflow/logistics/Delivery.class",
    }
    found = {}
    with zipfile.ZipFile(path) as outer:
        unique(outer.namelist(), "outer entry")
        if any(name.startswith("com/wintercogs/resourceflow/") or "/flowtest/" in name
               or name.endswith("/flow_fixture.nbt") for name in outer.namelist()):
            raise ValueError("production JAR is shaded or contains fixture classes/resources")
        meta = json.loads(outer.read("META-INF/jarjar/metadata.json"))
        jars = meta["jars"]
        unique([j["path"] for j in jars], "JiJ path")
        unique([(j["identifier"]["group"], j["identifier"]["artifact"]) for j in jars], "JiJ identifier")
        for j in jars:
            p = j["path"]
            if not p.startswith("META-INF/jarjar/") or ".." in PurePosixPath(p).parts:
                raise ValueError("invalid nested archive path " + p)
            # The metadata path must point at an actual readable archive.
            with zipfile.ZipFile(io.BytesIO(outer.read(p))) as nested:
                unique(nested.namelist(), "nested entry")
                if any(n.startswith(("example/flow_provider_a/", "example/flow_consumer_b/")) for n in nested.namelist()):
                    raise ValueError("player library contains the test addon in " + p)
                if nested.testzip() is not None: raise ValueError("CRC error in " + p)
                for role, marker in modules.items():
                    if marker not in nested.namelist(): continue
                    if role == "loader" and b'modId="resourceflow"' not in nested.read("META-INF/neoforge.mods.toml"):
                        raise ValueError("missing standalone NeoForge mod declaration")
                    if role in found: raise ValueError("duplicate " + role + " provider")
                    if not j["version"]["range"] or not j["version"]["artifactVersion"]:
                        raise ValueError("missing selection version for " + role)
                    found[role] = p
        if set(found) != set(modules): raise ValueError("missing JiJ modules: " + str(set(modules)-set(found)))
    print("verified JiJ resource classes:\n" + "\n".join(k + ": " + v for k,v in found.items()))

if __name__ == "__main__": verify(sys.argv[1])
