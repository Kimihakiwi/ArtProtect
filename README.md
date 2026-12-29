# ArtProtect

Independent Minecraft Paper auditing and recovery project by Kimihakiwi.

This repository contains an experimental independent implementation. It is not a renamed StellarProtect or CoreProtect fork, and neither upstream implementation is included. The functional requirements were informed by both products.

Target: Paper 1.21 through 26.4. Java 21 bytecode; use the JDK required by the server (Java 25 for 26.4). Maven build: `mvn clean package -DskipTests` (output `target/artprotect-1.0.0-dev.jar`); run `mvn clean verify` for automated tests. Paper loads the declared SQLite/MySQL JDBC libraries at runtime.

Version 1.0.0-dev adds opt-in asynchronous disk pre-spooling and recovery evidence for block drops and deaths, English/Korean messages with additive updates, and native optional Skript 2.16.2 note, server-ID and repair-preview syntax. The previous WorldEdit/FAWE and CraftEngine evidence and automatic-transfer checks remain. It retains previous logging, recovery, public API and Skript examples. Editor observations are never eligible for repair; observed editor sessions block experimental repair for the current server session because coverage is incomplete. See [development status and limitations](docs/STATUS.md). Repair remains disabled by default; this is not a production replacement.
