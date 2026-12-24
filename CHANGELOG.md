# Changelog

## Unreleased

- Run `compareApi` and `storageTest` on pull requests and before publishing
  release tags. Linux storage probes use the working directory owner's UID
  and GID on Linux hosts so Gradle can clean up the test files.

- Lock Gradle dependency versions, verify downloads with SHA-256 and use stable
  archive ordering and timestamps for the thin and bundled JARs.

- Retire the unused TileDB dependency, native build, `StoreType.TILEDB`,
  `TileDbConfig` and `TileDbEventStore`. Legacy payloads fail at startup.
  No plugin used TileDB. Set the [API baseline](standards.md#tiledb-removal-review)
  after retirement so the check covers all 411 remaining declarations.

- Add `compareApi` and run the CI test and coverage summary with JDK 17.

- Stage multi-file uploads and atomically rename new FS directories. For
  existing destinations and S3, attempt to restore earlier contents on
  failure. Review read/delete permissions and temporary disk requirements.
- Add a standalone filesystem example and pin the Gradle 8.14 distribution checksum.

- Route diagnostics through SLF4J and add an opt-in Go-compatible JSON
  configuration. Correct numeric severity filtering, default to INFO and
  retain status messages at restrictive SDK thresholds. Custom encoders
  should read SLF4J key/value pairs and expect SENDMESSAGE in place of MESSAGE.

- Honor explicit S3 disk sources and keys containing spaces. Join portable FS
  and S3 paths consistently. Existing S3 keys with redundant separators or
  literal backslashes may need migration.
- List nested files in key order in the configured store, excluding siblings.
  Stream disk transfers and stage local writes. S3 stream uploads now need
  writable temporary space. Run the optional FS and S3 comparison with
  `./gradlew storageTest` using Java 17 and Docker.

- Validate S3 connection settings before use and report failures through the
  manager and file store exceptions. S3 file stores now require a nonblank
  profile and a string `params.root`. Endpoint overrides exclude credentials,
  queries and fragments.
- Add `S3FailureKind.classify` for configuration, missing input, transient and
  other failures. Retry and exit decisions remain with the plugin.

- Report missing copy sources and store sessions instead of silently skipping
  transfers. Preserve S3 client failures through file store operations and
  directory uploads, and close downloads when destination setup fails.

- Stop S3 uploads when the local file cannot be read. Report local read and
  destination write failures through DataStoreException with the original cause.

- Allow actions with omitted or null attributes to initialize and use
  payload attributes for path substitution.
- Document and test action dispatch by name, ordered repeats and stopping
  on missing or failing runners, including propagation of the original cause.

- Add per-call VAR substitution to data source path lookup, reads, writes
  and file copies. Existing overloads keep literal paths. Each operation
  can supply different values without changing the original template.
  Test action attribute list expansion with deferred VAR tokens and
  document the difference between Java and Go generated keys.

- Resolve ENV in payload and action attributes. Keep payload ATTR tokens
  literal and resolve action ATTR tokens against the initialized payload
  (#1). Jobs referencing action-only sibling attributes now fail unless
  the payload supplies the key. Action values still override payload values
  in action paths. Preserve VAR tokens and omit template values from
  missing-variable errors.

- Test typed attribute defaults, required values, numeric limits and mixed
  lists. Document differences from Go for nulls and type conversions.

- Link actions to their payload in `PluginManager`, matching Go lookup order.
  Jobs that previously got an empty result for a missing action store, input
  or output now find a matching payload entry. Local matches still win.

- Test payload and action attribute values through both readers and document
  how Java and Go handle nulls and large integers.

- Accept mixed-case payload and action field names on read and write canonical
  names. Preserve payload `payloadAttributes` and action `params` as extra
  properties. As in Go, only `attributes` supplies attribute values.

- Preserve unknown JSON properties on payloads, actions, stores, inputs and
  outputs across edits. Serialize payload and action attributes directly under
  `attributes` instead of nesting them under `attributes.attributes`.

- Treat omitted or null stores, inputs and outputs as empty arrays on payloads
  and actions so lookups can continue to a configured parent (#11).

- Add offline payload parsing tests for the filesystem and S3 readers. Record
  compatibility and known differences against the Go SDK at `7fa12ab`.

- Run Java 17 tests and smoke-test both SDK JARs on pull requests and before
  release publication. Report JUnit results and JaCoCo line coverage, including
  changed lines on pull requests.

- Run SDK tests without cloud credentials using isolated filesystem fixtures.
  Check all six substitution tokens and remove the obsolete TileDB test.

## 1.1.5 (2026-12-22)

- Upload the bundled SDK JAR to an existing GitHub Release without replacing
  its notes or existing assets.

## 1.1.4 (2026-12-22)

- Document the 1.1.3 changes. No SDK code changed.

## 1.1.3 (2026-12-22)

- **Breaking change.** Replace `PayloadAttributes.getAlt1(key, type)` with
  `get(key, type)` and recompile. Existing binaries that invoke the removed
  method will fail with `NoSuchMethodError`. The one-argument `get(key)` remains available.
- Added `PayloadAttributes.get(key, type)` for runtime type checks. Both
  overloads return an empty Optional when the attributes map is null.
- Preserved underlying exceptions when S3 payload reads and file copies fail.
