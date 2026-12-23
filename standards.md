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

The [v1.1.5 inventory](api/1.1.5.txt) records public classes and interfaces and
their declared public and protected members from b4efb17. It covers the plugin
API and its storage, runner and event store subpackages. Treat existing public
symbols as compatibility-sensitive pending a support policy. Avoid depending
on new implementation helpers in the internal package.

Run `./gradlew compareApi` with JDK 17. The task builds the thin JAR
and compares javap -protected -s output
against the sorted public type blocks from the tagged build. Review changes
manually. This check cannot detect overload ambiguity, inlined constant changes
or behavioral incompatibility. Compile and run representative consumers too.
Review the proposed deprecation window and contract range before release.
