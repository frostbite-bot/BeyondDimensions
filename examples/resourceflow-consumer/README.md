# Third-party workshop

Compile `Workshop.java` with **only** the two Java 21 library JARs on the classpath. It does not
need a game process or BD. This is a portable third-party consumer example, not a separately
game-tested NeoForge mod. The sample uses an item *or* 1000 mB of fluid, an exact-grade catalyst,
two concrete outputs, and an empty bucket only when the bucket alternative was chosen.

From this repository after building the libraries (Unix):

```sh
classpath="storage-core/build/libs/storage-core-0.1.0-dev.jar:resourceflow-automation/build/libs/resourceflow-automation-0.1.0-dev.jar"
javac --release 21 -classpath "$classpath" -d /tmp/workshop examples/resourceflow-consumer/Workshop.java
java -classpath "$classpath:/tmp/workshop" example.workshop.Workshop
python3 tools/acceptance/resourceflow-jij.py build/libs/<BD-player-jar>
```

No dependency on the reference projects, no hidden private input, and no color/UI callback is
part of resource identity. The example is deliberately not a general recipe solver.
