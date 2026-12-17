"""Rebuild the external addon against only two published/locally built JARs; run the BD policy check."""
import argparse
from pathlib import Path
import os
import subprocess
import tempfile

p = argparse.ArgumentParser()
p.add_argument("storage_jar", type=Path)
p.add_argument("automation_jar", type=Path)
p.add_argument("--jdk", type=Path, help="JDK 21 home; otherwise javac/jar/java come from PATH")
a = p.parse_args()
here = Path(__file__).resolve().parent
repo = here.parent.parent
cp = os.pathsep.join(str(x.resolve(strict=True)) for x in (a.storage_jar, a.automation_jar))
def run(tool, *args):
    exe = a.jdk / "bin" / tool if a.jdk else tool
    subprocess.run([str(exe), *map(str, args)], check=True)
with tempfile.TemporaryDirectory(prefix="resourceflow-external-") as tmp:
    tmp = Path(tmp)
    addon, host = tmp/"addon", tmp/"host"
    addon.mkdir(); host.mkdir()
    run("javac", "--release", "21", "-sourcepath", str(tmp/"no-sources"), "-cp", cp, "-d", addon, *sorted((here/"src").rglob("*.java")))
    # There is no BD, NeoForge, Minecraft, or host artifact on the addon compiler class path.
    addonjar = tmp/"external-addon.jar"
    run("jar", "--create", "--file", addonjar, "-C", addon, ".")
    cp = cp + os.pathsep + str(addonjar)
    policy = repo/"src/main/java/com/wintercogs/beyonddimensions/integration/resourceflow/NetworkFlowOrder.java"
    run("javac", "--release", "21", "-sourcepath", str(tmp/"no-sources"), "-cp", cp, "-d", host,
        policy, *sorted((here/"host").rglob("*.java")))
    run("java", "-cp", cp + os.pathsep + str(host),
        "com.wintercogs.beyonddimensions.integration.resourceflow.ExternalAddonCheck")
