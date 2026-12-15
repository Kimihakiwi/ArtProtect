# ArtProtect

Independent Minecraft Paper auditing and recovery project by Kimihakiwi.

This repository contains an experimental independent implementation. It is not a renamed StellarProtect or CoreProtect fork, and neither upstream implementation is included. The functional requirements were informed by both products.

Target: Paper 1.21 through 26.4. Java 21 bytecode; use the JDK required by the server (Java 25 for 26.4). Maven build: `mvn clean verify`.

Version 0.7.0-dev adds same-stack structured item search, permission-bound asynchronous repair API and a Skript command wrapper example. All earlier logging and conservative repair functions remain. See [development status and limitations](docs/STATUS.md). Repair remains disabled by default; this is not a production replacement.
