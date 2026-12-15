# ArtProtect

Independent Minecraft Paper auditing and recovery project by Kimihakiwi.

This repository contains an experimental independent implementation. It is not a renamed StellarProtect or CoreProtect fork, and neither upstream implementation is included. The functional requirements were informed by both products.

Target: Paper 1.21 through 26.4. Java 21 bytecode; use the JDK required by the server (Java 25 for 26.4). Maven build: `mvn clean verify`.

Version 0.4.1-dev adds conservative same-session simple-block history chains and read-only MySQL historical import, and retains the 0.4.0-dev conservative whole-stack container layout repair, observed transfer quantities and richer entity evidence. Durable recovery batches, incomplete repair review, sign metadata repair and local retention remain. Earlier network lookup, repair previews, exports, statistics and selection support remain. It must not replace a production protection plugin until the compatibility, durability and recovery tests have passed. See [development status and limitations](docs/STATUS.md). Repair remains disabled by default.
