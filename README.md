# CC Java SDK

This is the SDK implementation for authoring Java cloud compute plugins.

## Run a local plugin

Use Java 17 from the repository root. The first build downloads dependencies.
On Windows replace `./gradlew` with `.\gradlew.bat`.

```sh
./gradlew clean shadowJar
./gradlew -p examples/fs clean run
./gradlew -p examples/fs run -Pjob=missing
```

The [standalone Gradle project](examples/fs/build.gradle) uses the single
bundled JAR in `build/libs`. It sets `CC_STORE_TYPE=FS`, `FSB_ROOT_PATH` to
the absolute example directory, `CC_ROOT=.`, `CC_PAYLOAD_ID=job` and
`CC_EVENT_IDENTIFIER=1`. No credentials or Docker are needed.
[Publish](examples/fs/src/main/java/Publish.java) registers the `publish`
action in [job/payload](examples/fs/job/payload). Keep the top-level
`"attributes": {}` even when empty. The second command copies both input
files to `examples/fs/build/output/files`. Expect `1` in `count.txt` and
`Hello from Cloud Compute` in `message.txt`. The last command intentionally
fails at startup with `NoSuchFileException` for `missing/payload`.

Report problems through [SDK issues](https://github.com/USACE-Cloud-Compute/cc-java-sdk/issues)
with the SDK and Java versions, backend and a synthetic reproducer. See
[standards](standards.md) and [contributing](CONTRIBUTING.md).

## Payload attributes

Use `get(key, type)` to check the value type when reading an attribute.
The plugin decides which attributes are required.

```java
PayloadAttributes attrs = payload.getAttributes();
String simulation = attrs.get("simulation", String.class)
    .orElseThrow(() -> new IllegalArgumentException("Missing simulation"));
int count = attrs.get("count", Integer.class).orElse(1);
```

A missing map, absent key or JSON null returns `Optional.empty()`. A type mismatch
throws `IllegalArgumentException` with the original `ClassCastException` as its cause.
Use boxed types such as `Integer.class`. The SDK leaves blank strings unchanged
and does not convert values or check collection element types.

Existing calls to `get(key)` still work, but cannot check the requested type at
runtime.

### Defaults and type errors

For `attrs.get("iterations", Integer.class).orElse(5)`, the default applies
only when the Optional is empty. A type error occurs during `get`, before
`orElse` or `orElseThrow` runs. A supplied zero stays zero. The same rule
preserves `false` and empty strings for Boolean and String lookups.

The same JSON can produce different results in the Go SDK at `7fa12ab`.

| JSON value for `iterations` | Java expression above | Go `GetIntOrDefault("iterations", 5)` |
| --- | --- | --- |
| Key absent | 5 | 5 |
| `null` | 5 | 0 |
| `"42"` | Type error | 42 |
| `2.5` | Type error | 2 |
| `"not-a-number"` | Type error | 5 |

For `"debug": "maybe"`, Java's `get("debug", Boolean.class)` throws
`IllegalArgumentException`. Go's `GetBoolean("debug")` returns false
without an error. Use JSON booleans and integer literals within the Java
`Integer` range for these two fields when sharing jobs across SDKs.

### Values on first read

Before substitution, payload and action attributes are separate. In the
[`attributes` fixture](src/test/resources/go-payloads.json), the payload has
`count` 12 and the first action has `count` 7. Both the filesystem and S3 readers
return these Java types for the example values.

| JSON input | Java | Go |
| --- | --- | --- |
| `"001"` | `String` with leading zeros | `string` with leading zeros |
| `true` | `Boolean` | `bool` |
| `12` | `Integer` | `float64` |
| `2.5` | `Double` | `float64` |
| `["a", false, 3]` | `List` containing a `String`, a `Boolean` and an `Integer` | `[]any` containing a `string`, a `bool` and a `float64` |
| `{"token":"{ENV::EVENT_ID}"}` | `Map` with the literal token | `map[string]any` with the literal token |

For `"nothing": null`, Java keeps the key with a null value and Go keeps it
with a nil value. Java's `attrs.get("nothing")` returns an empty Optional,
as it does for a missing key. When the attribute map is present, use
`attrs.getAttributes().containsKey("nothing")` to distinguish the two.

In `largeInteger`, Java reads `9007199254740993` as an exact `Long`.
Go rounds it to `9007199254740992` in a `float64`. Plugins using this number
as an event ID could look up different events for the same payload.

### Substitution during initialization

`PluginManager` resolves templates before action dispatch. The lookup scope
depends on where the template appears.

| Template location | Available values |
| --- | --- |
| Payload attributes | Environment variables only. `{ATTR::key}` stays literal. |
| Payload input and output names, paths and data paths | Environment and initialized payload attributes |
| Action attributes | Environment and initialized payload attributes |
| Action input and output names, paths and data paths | Environment and both attribute maps. Action values win. |

For example, suppose the payload sets `root` to `{ENV::CC_ROOT}` and
`CC_ROOT=jobs`. An action with `root=local` and `source={ATTR::root}`
gets `source=jobs`. Its output path `{ATTR::root}/{ATTR::source}` becomes
`local/jobs`. Move any value referenced by a sibling action attribute
to the payload if the job previously relied on action-local lookup.

An empty environment value inserts an empty string. A missing environment
variable or missing top-level attribute in an active lookup causes
`IOManager.InvalidDataStoreException` with an
`InvalidSubstitutionException` cause. Go at `7fa12ab` can silently insert
an empty string for a missing environment variable.

Store parameters and `{VAR::file}` tokens are outside this initialization step.

### Expanding an action attribute over a list

Given a payload attribute `"sites": ["a", "b"]`, the action attribute
`"job": "{ATTR::sites[]}/{VAR::run}"` expands during initialization.
Java replaces `job` with two entries.

```json
{"job-0": "a/{VAR::run}", "job-1": "b/{VAR::run}"}
```

An action output path of `{ATTR::job-1}.bin` becomes `b/{VAR::run}.bin`.
Supplying `Map.of("run", "trial")` for a file operation resolves that path
to `b/trial.bin`. The action attribute retains its VAR token.

**Open compatibility question.** Should generated keys use list indices
or values? Java uses indices for this example.
Go (`7fa12ab`) uses values, producing `job-a` and `job-b`. Jobs that
look up generated keys need to account for this difference.

### Choosing a file at runtime

Use `{VAR::name}` in a data source's `paths` when a plugin chooses a value
for each file operation. For example, an output named `results` could have
the following path.

```json
{"paths": {"default": "{ENV::CC_ROOT}/{ATTR::scenario}/{VAR::run}.bin"}}
```

With `CC_ROOT=jobs` and `scenario=base`, these calls write to
`jobs/base/first.bin` and `jobs/base/second.bin` in the output store.

```java
action.put(firstBytes, "results", "default", null, Map.of("run", "first"));
action.put(secondBytes, "results", "default", null, Map.of("run", "second"));
```

Both actions and payloads accept a final `Map<String, String>` argument on
`get`, `getInputStream`, `put`, `copyFileToLocal`, `copyFilesToLocal`,
`copyFileToRemote` and `copyFilesToRemote`. Preview the resolved path with
`source.getPath("default", vars)`. The stored template stays unchanged.

Only the selected store path is expanded. Data paths, names and local copy
arguments stay unchanged. Values are inserted literally in one pass. An empty
string removes the token. Missing keys leave tokens in the path, including
when you call an overload without a map. Supply trusted path components and
validate any user-provided values before calling the SDK.

## Running actions

Actions may omit `attributes` or set it to `null`. In either case, action
paths can still reference payload attributes during initialization.

Register each runner class with `ActionRunnerRegistry.getInstance().registerActionRunnerClass(name, runnerClass)`.
`PluginManager.RunActions()` matches the exact, case-sensitive action `name`.
For example, an action with name `prepare` and type `run-steady` requires a
registration for `prepare`. Each occurrence gets a fresh runner through its
public no-argument constructor, in payload order. Runners extending
`ActionRunnerBase` receive the manager, current action, name and logger before `Run()`.

An unregistered name stops execution with an `ActionRunnerException` identifying
the name. If a runner throws an exception, execution stops and the SDK wraps
that exception as the cause of an `ActionRunnerException`. The calling plugin
decides how to report the failure and which exit code to return.

## Store and data source lookup

`PluginManager` links each action to its payload. An action searches its own
entries first, then the payload. Names are case-sensitive and the first match
in each array wins. A missing name returns `Optional.empty()`.

- `getStore` searches stores.
- `getInputDataSource` and `getOutputDataSource` search only the requested
  direction, including when the search reaches the payload.
- `getDataSource` with `DataSourceIOType.ANY` checks action inputs, action
  outputs, payload inputs, then payload outputs.

For example, in [the lookup fixture](src/test/resources/lookup.json), an
action input lookup for `result` finds the payload input. An `ANY` lookup
finds the action output. If you deserialize a payload outside `PluginManager`,
call `action.setParent(payload)` to enable fallback.

## Filesystem and S3 storage

Use `CC_STORE_TYPE=FS` with a writable `FSB_ROOT_PATH` for mounted files.
S3 is the default. CC reads `payload` and input objects under
`CC_ROOT/CC_PAYLOAD_ID`. CC writes and pulls output objects under
`CC_ROOT/CC_MANIFEST_ID`. For disk uploads pass the full local source filename.
S3 retains its legacy lookup under the manifest path for an empty source.

Plugin file stores use `params.root`. Use a relative root (or an empty string)
for portable jobs. An absolute filesystem root selects a separate trusted directory.
Object paths use forward slashes. The SDK converts backslashes, collapses redundant
separators, skips single dots and rejects parent segments and drive-qualified keys.
Check existing S3 jobs for literal backslashes, leading or repeated slashes before
upgrading. The SDK does not migrate old objects. Directory walks return sorted
keys including the relative store prefix, skip sibling prefixes and visit nested files.
Use a distinct name for each file and directory. An empty listing yields no files.

Disk transfers and file-store streams use streaming from the first byte.
S3 file-store uploads spool the input to temporary disk for a known length and retries.
Allow writable JVM temporary space for one object per concurrent upload. Local writes
use a sibling staging file. A failed read preserves the previous file. Directory
downloads can leave earlier files in place if a later file fails. Byte-array methods
and JSON payload parsing still require memory proportional to the input.

### Multi-file uploads

`copyFilesToRemote` orders files by normalized key and rejects duplicates.
For a new, non-root FS destination, it stages the directory beside its target
and publishes it with one atomic rename. The mount must support atomic moves.
Empty directories produce no objects. One-file transfers still use a single put.

For existing directories, store roots and S3, reserve temporary disk for
all incoming files and the previous contents of every affected key, in
addition to the per-upload space above. The SDK reads these before writing.
S3 jobs need read, write and delete access and must be able to distinguish
missing keys from denied reads. An ambiguous read failure stops publication.
Check write-only profiles before upgrading.

On a write failure the SDK tries to restore original bytes and delete new
keys in reverse order, including the last attempted key. Inspect suppressed
exceptions for recovery failures. This requires exclusive writers. Readers
can observe intermediate states. Crashes, delayed requests and failed recovery
can leave partial results. Object metadata and version history are outside
this guarantee. Use a fresh output prefix per job and release it to consumers
only after success. Independent calls to `put` are separate operations.

Java registers FS and S3 file stores.
The comparison covers only FS and S3. The proposed data-store schema at
[cc50e8b](https://github.com/USACE-Cloud-Compute/cc-standards/blob/cc50e8b/sdk-json-contracts/schema/data-store.schema.json)
omits TILEDB and permits an absent profile. Java requires a profile and string
root for S3 and reads the region from `<profile>_AWS_DEFAULT_REGION`.

### Migrating TileDB jobs

The SDK retired the unused TileDB backend and removed `StoreType.TILEDB`, `TileDbConfig` and
`TileDbEventStore`. The shared EventStore interfaces remain. A payload with
`"store_type":"TILEDB"` fails during startup with `InvalidDataStoreException`
caused by Jackson's `InvalidFormatException`. No fallback store is selected.

Check registered payloads and plugin dependencies before upgrading. Keep affected
jobs on their existing image while migrating. For file-based processing, export
arrays and metadata with the existing reader, update the plugin to read those
files from FS or S3 and verify results before changing the registered image.
Changing the store name alone cannot convert the data. Jobs requiring array
queries need a replacement implementation.

## S3 connections and failures

The payload store uses the prefix `CC`. Each S3 file store uses its own nonblank
`profile` and requires a string `params.root`. An explicit empty string is valid.
For each prefix, set these nonblank environment variables, replacing `<profile>`
with the prefix.

- `<profile>_AWS_DEFAULT_REGION`
- `<profile>_AWS_S3_BUCKET`
- `<profile>_AWS_ACCESS_KEY_ID`
- `<profile>_AWS_SECRET_ACCESS_KEY`

Leave `<profile>_AWS_ENDPOINT` unset or empty for the default endpoint. An HTTP
or HTTPS override uses path-style addressing and must omit user information,
query parameters and fragments. Connection checks run locally. They do not
verify bucket existence, credentials or access permissions.

During startup, `PluginManager.getInstance()` reports S3 connection failures
through `IOManager.InvalidDataStoreException`. A file store connection also
retains `ConnectionDataStore.FailedToConnectError` in the cause chain.
Call `usace.cc.plugin.api.cloud.aws.S3FailureKind.classify(error)` on the
caught exception to inspect typed causes, AWS error codes and HTTP status.

| Result | Examples |
| --- | --- |
| `CONFIGURATION` | Missing required setting, invalid endpoint, unknown bucket or access key ID |
| `MISSING_INPUT` | Missing local file or S3 `NoSuchKey` |
| `TRANSIENT` | Socket or API timeout, throttling, HTTP 408, 429, 500, 502, 503 or 504 |
| `OTHER` | Access denied, ambiguous 404 without an S3 error code, unrecognized failures |

The host plugin decides whether to retry or exit. Avoid logging raw exception
chains because upstream errors can contain sensitive request details.

## Structured logging

The SDK uses SLF4J 2 to pass typed fields and severity to the host's logging
system. The small CC wrapper handles thresholds and status metadata. Logback
and its JSON encoder handle output, escaping and timestamps. Writing JSON
directly would bypass host routing and require maintaining a second formatter.
The bundled JAR still includes Logback.

HMS Runner consumes the bundled JAR. Keep its provider when using that artifact.
To select another SLF4J 2 provider with the thin Maven artifact, exclude both
`ch.qos.logback` and `net.logstash.logback` on the SDK dependency and supply
one provider at runtime. Check `runtimeClasspath` for other bindings.
The example XML requires Logback and the encoder.

To try the Go-compatible stdout format, start Java with
`-Dlogback.configurationFile=cc-slog.xml` before `-jar`. This selects the
[example configuration](src/main/resources/cc-slog.xml) for the whole process.
It routes `PluginManager` and `usace.cc.*` to JSON and other loggers at WARN
or higher to stderr. For action runners with other names, copy the configuration
and add a logger entry for each runner name using the same CC appender.
Hosts with existing logging policies can reuse just the encoder.

```java
pm.log.info("ready", "count", 2, "ok", true);
pm.log.sendMessage("done", "progress", 100, "channel", "status");
```

Set `CC_LOGGING_LEVEL` to DEBUG (1–29), INFO (30–59, default), WARN (60–69)
or ERROR (70 and above). This corrects the old reversed numeric comparison.
ACTION uses INFO severity. SENDMESSAGE bypasses the SDK threshold and needs
INFO enabled in the host. It defaults to channel `status` and includes
`CC_MANIFEST_ID` and `CC_PAYLOAD_ID` as `manifest` and `payload` (empty if unset).
The SDK adds `event` when `CC_EVENT_IDENTIFIER` is set. Only pass safe identifiers,
messages and fields. Caller-supplied strings are emitted verbatim. Never pass
credentials, signed URLs, payload contents or raw exception messages.

`./gradlew test --tests '*LoggingTest'` compares six decoded JSON records with
[stdout captured](src/test/resources/logging/go.jsonl) from cc-go-sdk
`7fa12ab`. To reproduce, run
`go run -mod=readonly ../cc-java-sdk/src/test/resources/logging/reference.go`
from that Go checkout. The test validates timestamps independently and ignores
object key order. It covers stdout only. It does not deliver to a Go MessageWriter
or exit the JVM on failure.

## Building

Use Java 17 and the checked-in Gradle wrapper (no separate Gradle install needed):

```sh
./gradlew build             # Compile, test, and build the SDK JAR
./gradlew compareApi        # Compare the thin JAR with the API at f783589
./gradlew clean build shadowJar  # Build and test both JARs without Docker
./gradlew shadowJar        # Build a bundled JAR containing dependencies
```

Outputs are in `build/libs/`. The normal SDK JAR is for Maven/Gradle consumers;
the `-all.jar` is the bundled distribution.

`compareApi` checks the [411 declarations present after TileDB retirement](standards.md#tiledb-removal-review).
It reports additions and fails on missing or changed declarations.

`docker build .` runs the Java 17 build and tests. Publishing stays in the
release workflow. `Dockerfile.dev` provides a JDK for a checkout mounted
at `/cc-java-sdk`. Use the checkout's Gradle wrapper.

Gradle checks the resolved versions against the lockfiles and downloads against
`gradle/verification-metadata.xml`. See [dependency maintenance](CONTRIBUTING.md#dependency-maintenance)
for the offline build and JAR comparison.

## Automated releases

The workflow in `.github/workflows/release.yml` runs when a tag matching `v*`
is pushed. It validates that the tag is `vMAJOR.MINOR.PATCH` (for example,
`v1.1.3`; prereleases and leading zeros are not supported), then:

1. Builds the SDK and bundled JAR using Java 17.
2. Publishes `usace.cc:cc-java-sdk:<version>` to
   [GitHub Packages](https://github.com/USACE-Cloud-Compute/cc-java-sdk/packages).
3. Attaches the bundled JAR to the existing GitHub Release or creates a release
   with generated notes if needed. Existing notes and same-name assets are preserved.

### Verification before publishing

Pull requests and release tags run the [same verification steps](.github/actions/verify/action.yml)
on Ubuntu with Temurin 17. Pull requests use read-only repository access.
The release workflow proceeds to publication only after verification succeeds.

To repeat CI verification locally, start Docker with Linux containers and run

```sh
./gradlew --no-daemon clean build shadowJar compareApi storageTest
```

The API check and [storage comparison](#optional-storage-comparison) run
on every pull request and release tag. Check the Gradle log for the API
counts and the host and Linux results for FS and S3Mock.

The Gradle build runs JUnit and checks a small consumer against each JAR.
The thin JAR uses its runtime dependencies. The bundled JAR runs with only
the consumer and the distribution on its classpath. The consumer reads JSON,
looks up a typed attribute and checks missing values and type errors.

GitHub Actions summarizes JUnit and JaCoCo results and uploads available XML
and HTML reports as `java-17-reports`, including on failure. Pull requests
also report coverage for executable lines added or modified under
`src/main/java` relative to the PR base. A line counts as covered when
at least one instruction ran. Changes without executable Java lines show
`N/A`. The proposed 80% changed-line target is informational.

The tag, without its `v`, supplies the published version through Gradle's
`releaseVersion` property. No matching version edit in `build.gradle` is needed.
Local builds retain the default version in that file; to build a release version
locally, use `./gradlew clean build shadowJar -PreleaseVersion=1.1.3`.

### Publishing a release

Merge the workflow and desired SDK changes first, then tag the intended commit:

```sh
git tag -a v1.1.3 -m "Release v1.1.3"
git push origin v1.1.3
```

Use a new version for each release (`v1.1.2` already exists). Pushing this workflow
does not retroactively release existing tags. Do not move tags or overwrite
published versions. Tag the commit you intend to ship, and restrict release-tag
creation with repository rulesets where appropriate.

The workflow uses the automatic `GITHUB_TOKEN`; no publishing PAT is normally
needed. Repository/organization policy must allow Actions to write repository
contents and packages. If a package already exists, ensure this repository has
permission to publish to it.

The workflow publishes to GitHub Packages before attaching the bundled JAR.
If publication succeeds but the final step fails, finish the GitHub Release
manually to avoid republishing the same Maven version. Pushing a new tag triggers
the workflow, including when GitHub creates the tag as part of a release.

### Consuming the SDK

Configure the Maven repository
`https://maven.pkg.github.com/usace-cloud-compute/cc-java-sdk` and depend on
`usace.cc:cc-java-sdk:<version>`. Maven dependency metadata supplies the SDK's
dependencies; consumers normally do not need the bundled JAR.

GitHub's Maven registry requires authentication even for public packages.
For local downloads, use a GitHub username and a classic PAT with `read:packages`
(plus any required organization authorization). Consumer Actions workflows can
use their `GITHUB_TOKEN` where package access permits it. Never commit tokens.

## Local tests

Run `./gradlew test` with Java 17. On Windows use `.\gradlew.bat test`.
Once Gradle has cached the dependencies, use `./gradlew --offline test --rerun-tasks`
to repeat the suite. Gradle offline mode only controls dependency resolution.

The tests need no AWS credentials, running services or preconfigured storage.
Each manager case starts a fresh Java process with an explicit filesystem
environment and its own temporary directory. The fixture in `src/test/resources/payload`
uses the local store. The tests seed files as needed and JUnit removes them afterward.
S3 tests use client stubs and offline client construction. Live S3 is outside this suite.

Open `build/reports/tests/test/index.html` for JUnit results and
`build/reports/jacoco/test/html/index.html` for coverage, including the child JVMs.

### Optional storage comparison

With Java 17 and Docker running Linux containers, run from the repository root.

```sh
./gradlew storageTest
```

On Windows use `.\gradlew.bat storageTest`. To run one case, select
`storageHostFs`, `storageHostS3`, `storageLinuxFs` or `storageLinuxS3`.
Only `storageHostFs` can run without Docker. The normal `test` and `build`
tasks skip this comparison. Docker needs `adobe/s3mock:3.12.0` and
`eclipse-temurin:17-jdk-jammy`. Allow several GiB of free disk space.
The package-private [StorageProbe](src/test/java/usace/cc/plugin/api/cloud/aws/StorageProbe.java)
runs separately from the default JUnit suite. It runs FS and S3 on the host and in Linux with a temporary bind mount.
Each S3 run uses a fresh S3Mock bucket, fixture credentials and a loopback port.
No AWS account is required. The probe covers CC payload and object operations,
plugin file copies, nested sidecar files, key boundaries, missing inputs and
interrupted streams. Timeout tests use the offline client stub.

Each run transfers 128 MiB with a 96 MiB Java heap cap and reports the sum of
heap pool peaks. Pool peaks may occur at different times. This metric excludes
native memory and the S3Mock process.

### Go payload parsing baseline

Run `./gradlew test --tests '*GoPayloadCompatibilityTest'` with Java 17.
The [19 fixtures](src/test/resources/go-payloads.json) run through
`CcStoreLocal.getPayload()` in one isolated JVM and `CcStoreS3.readPayload()`
with an in-memory S3 client. JUnit reports one filesystem group and 19 S3 cases.
The tests stop before store connections, substitution, validation and dispatch.

The reference is [cc-go-sdk at 7fa12ab](https://github.com/USACE-Cloud-Compute/cc-go-sdk/tree/7fa12ab571fd543eb0b29c538dafa57e78ad49c3).
To review an expectation, decode each top-level fixture value independently
with Go's `json.Unmarshal` into a fresh `cc.Payload`. Inspect the fields before
marshalling because Go omits empty attribute maps on output. The Java suite
uses reviewed assertions and needs no Go installation or sibling checkout.

Both SDKs accept omitted, null and empty collections, retain repeated actions
in order, parse scoped attributes and store references, and accept unnamed
stores and actions at this stage. Both accept extra fields on stores, inputs
and outputs and reject an object in place of the actions array. In Java, omitted
or null `stores`, `inputs` and `outputs` become empty arrays on payloads and
actions. Omitted or null `attributes` and top-level `actions` remain null.

Both Java readers retain unknown JSON properties on payloads, actions, stores,
inputs and outputs. After editing a known field, the tests serialize the payload
with Jackson and compare `future` with its original value at the same JSON path.
Payload and action attributes serialize directly under `attributes`.

Both readers match payload and action field names case-insensitively. For example,
`Actions`, `Name` and `Type` serialize as `actions`, `name` and `type`.
Attribute map keys retain their case.

Use `attributes` for both payload and action configuration. The SDK preserves
payload `payloadAttributes` and action `params` as extra JSON properties.
Neither supplies values to `getAttributes()`, even when `attributes` is absent.
Store `params` still configures the store.

The [test](src/test/java/usace/cc/plugin/api/GoPayloadCompatibilityTest.java)
keeps known parsing differences in `checkJavaDifference`. A passing test there confirms
the observed Java behavior. Move the case into the shared checks when resolved.

| Fixture | Go observation | Current Java observation |
| --- | --- | --- |
| `unknownRoot`, `unknownAction`, `unknownStore`, `unknownInput`, `unknownOutput` | Ignores `future` and keeps known fields | Retains `future` on serialization |
| `unknownStoreType` | Retains the string `S4` | Rejects the unknown enum value |
| `largeInteger` | Decodes the attribute as 9007199254740992 | Preserves 9007199254740993 as a Long |
