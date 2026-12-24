# SDK standards review

The [requirements](https://github.com/USACE-Cloud-Compute/cc-standards/blob/cc50e8b/standards.md)
and [Java style](https://github.com/USACE-Cloud-Compute/cc-standards/blob/cc50e8b/styles.md)
at cc50e8b are proposals. No adopted revision or approved contract range has been identified.

## Storage and logging

For STD-STR-001 through 007 run the [storage comparison](README.md#optional-storage-comparison).
The late-write test checks byte recovery and listing contents after an acknowledged
write is reported as failed. Existing prefixes and S3 still need a reader protocol
for strict STD-STR-006 visibility. Agree with consumers on versioned output prefixes
and a single published reference before changing paths. Inventory legacy keys
with repeated separators or backslashes before migrating a bucket.

For section 6.3 the Maven publication currently brings Logback and the encoder
as runtime dependencies. The bundled JAR embeds them. Preserve that JAR for
existing consumers. Test the thin artifact with a host-selected SLF4J 2 provider
and the bundle with cc-slog.xml before changing dependency defaults.

## Role support decision for issue 12

[Issue 12](https://github.com/USACE-Cloud-Compute/cc-java-sdk/issues/12) covers
both payload and plugin S3 stores. The SDK currently uses static credentials
for each profile. Proposed for review by maintainers and plugin owners:

- Keep the current default. Require an explicit profile choice for attached
  or assumed roles. Reject conflicting or incomplete settings before opening a client.
- Decide which workload providers and source identity are permitted, whether
  cross-account use is supported, and how to configure region and endpoint
  separately for S3 and STS. Avoid silently switching identities on failures.
- Test profile isolation, expiry and refresh, denied access, cleanup and redacted
  failures with stub providers before an approved integration run.

## API compatibility

Run `./gradlew compareApi` with JDK 17. The task builds the thin JAR and
compares its public types and their public and protected members with the
[baseline at f783589](api/f783589.txt). The inventory contains the sorted
public type blocks from `javap -protected -s` for classes under `usace/cc/`.
Compile and run representative consumers too. The check cannot detect
overload ambiguity, inlined constant changes or behavioral incompatibility.

### TileDB removal review

No plugin used TileDB, as confirmed by the maintainer. The original
[v1.1.5 inventory](api/1.1.5.txt) predates retirement and remains available
for historical comparisons. Its 24 missing declarations reflect when the
baseline was taken. The active baseline covers the 388 retained declarations
and all 23 additions since v1.1.5. No exclusions are needed.

A direct comparison of the two thin JARs using `javap -protected -s`
confirmed that all 23 additions survived unchanged. The only differences
among the 435 declarations in 9215676 were these removals.

| Owner | Count | Removed declarations |
| --- | ---: | --- |
| StoreType | 1 | `TILEDB` |
| TileDbConfig | 10 | Class, constructor, `s3Id`, `s3Key`, `s3Region`, `s3Bucket`, `s3Endpoint`, `uri`, `getTileDbConfig`, `close` |
| TileDbEventStore | 13 | Class, constructor, `close`, `rawSession`, `connect`, both overloads each of `putMetadata` and `getMetadata`, `createArray`, `putArray`, `getArray`, `toArrayResult` |

The local workspace search for `TILEDB`, `TileDbConfig` and `TileDbEventStore`
found six comments in HMS Runner b57ff4c and no downstream Java usages
or example payload matches. This supports the unused API rationale under
proposed STD-VER-002 at cc50e8b. External callers referencing the removed
symbols would still need to [update their code](README.md#migrating-tiledb-jobs).
