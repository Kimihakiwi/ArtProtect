# Changelog

## 0.9.0-dev
- Added optional WorldEdit/FAWE session evidence and bounded, experimental synchronous WorldEdit block observations. No FAWE extent interception or editor repair.
- Added CraftEngine custom block/furniture place and break event evidence with provider IDs.
- Tightened automatic-transfer observation: matching inventory identity, unchanged unrelated slots, paired net-delta classification and before/after counts.
- Fail closed for experimental repair after detected editor session creation or editor hook setup failure. Existing records, identifiers, APIs, permissions and schema remain compatible.
- Java 21 compilation, 114 standalone Java checks and two Python importer tests passed; actual editor/plugin runtime and full Maven/JDBC integration remain unverified.

## 0.8.0-dev
- Added opt-in quantity-conserving container regrouping, online player storage layout and existing item-frame rotation repair.
- Added UUID-scoped current-session observation, exact-state check, durable intents and undo for the new subject types.
- Added template comments to newly merged configuration keys without rewriting existing text.
- Kept previous layout records, commands, permissions, API signatures, configuration values and database schema.
- Verified Java 21 compilation against supplied Paper 1.21 API; 100 standalone Java checks and two Python importer tests passed. Maven/JDBC and actual Paper runtime remain unverified.

## Earlier versions
Full prior release notes (0.3.0-dev through 0.7.0-dev) and earlier retained functionality: [docs/STATUS.md](docs/STATUS.md).
