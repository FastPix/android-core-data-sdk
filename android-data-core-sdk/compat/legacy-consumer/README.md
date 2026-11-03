# Legacy consumer (binary compatibility)

Integrations written and compiled against SDK 1.3.1: one in Kotlin (default arguments, `copy`,
destructuring) and one in Java (full constructors, setters). `BinaryCompatibilityTest` loads the
compiled classes from `src/test/resources/compat/legacy-consumer-1.3.1.jar` and runs them against
the current SDK, without recompiling. A removed or changed public signature fails with
`NoSuchMethodError`, and a new abstract listener method with `AbstractMethodError`.

The sources here are not part of any build. After changing them, regenerate the jar:

    JAVA_HOME=/path/to/jdk17 ./build-legacy-consumer.sh
