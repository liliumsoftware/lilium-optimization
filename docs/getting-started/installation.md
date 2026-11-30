---
description: >-
  Requirements, building lilium-optimization from source and declaring the Maven dependency.
---

# Installation

## Requirements

--8<-- "README.md:requirements"

## Build from source

--8<-- "README.md:installation"

`clean install` runs the whole build (Checkstyle, compilation, every test, the Javadoc) before it puts the JAR into
your local Maven repository. Add `-DskipTests` to install faster.

## Maven dependency

--8<-- "README.md:dependency"

With Gradle, add `mavenLocal()` to your repositories and the same coordinates as an `implementation` dependency.

## Logging

The library logs through SLF4J and ships no logging backend: add the one your application uses (Logback, Log4j 2,
`slf4j-simple`). Without one, SLF4J prints a single warning and discards the messages. Warnings are rare: they report
a search that stopped at a safety cap, or a configuration the library corrected.

Next: [the quick start](quick-start.md).
