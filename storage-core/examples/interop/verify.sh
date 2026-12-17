#!/bin/sh
# JAVA_HOME must point to a Java 21 JDK. Optional first argument: an existing storage-core JAR.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
src="$here/../../src/main/java"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp"/core "$tmp"/a "$tmp"/b "$tmp"/host "$tmp"/c
if [ "$#" -gt 0 ]; then
  lib=$1
else
  find "$src" -name '*.java' > "$tmp/sources"
  "$JAVA_HOME/bin/javac" --release 21 -d "$tmp/core" @"$tmp/sources"
  lib="$tmp/core.jar"
  "$JAVA_HOME/bin/jar" cf "$lib" -C "$tmp/core" .
fi
"$JAVA_HOME/bin/javac" --release 21 -cp "$lib" -d "$tmp/a" "$here/provider-a/ProviderA.java"
# Separate compilation: no provider source, classes or JAR on this classpath.
"$JAVA_HOME/bin/javac" --release 21 -cp "$lib" -d "$tmp/b" "$here/consumer-b/ConsumerB.java"
"$JAVA_HOME/bin/javac" --release 21 -cp "$lib" -d "$tmp/c" "$here/relay-c/RelayC.java"
"$JAVA_HOME/bin/java" -cp "$lib:$tmp/a" addon.a.ProviderA "$tmp/wire"
"$JAVA_HOME/bin/java" -cp "$lib:$tmp/c" addon.c.RelayC "$tmp/wire" "$tmp/restored"
cmp "$tmp/wire" "$tmp/restored"
"$JAVA_HOME/bin/javac" --release 21 -cp "$lib:$tmp/a:$tmp/b" -d "$tmp/host" "$here/host/Interop.java"
"$JAVA_HOME/bin/java" -cp "$lib:$tmp/a:$tmp/b:$tmp/host" example.host.Interop "$tmp/restored"
