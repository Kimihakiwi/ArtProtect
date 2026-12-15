# ArtProtect

Independent Minecraft Paper auditing and recovery project by Kimihakiwi.

This repository contains an experimental independent implementation. It is not a renamed StellarProtect or CoreProtect fork, and neither upstream implementation is included. The functional requirements were informed by both products.

Target: Paper 1.21 through 26.4. Java 21 bytecode; use the JDK required by the server (Java 25 for 26.4). Maven build: `mvn clean verify`.

Version 0.5.0-dev adds conservative configuration upgrades, optional Vault balance observations and teleport-death suspicion evidence with EssentialsX/CMI hooks. Earlier logging, repair previews, conservative block/sign/container recovery and database migration remain. See [development status and limitations](docs/STATUS.md). Repair remains disabled by default; this is not a production replacement.
