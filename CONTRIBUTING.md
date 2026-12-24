# Contributing to the Java SDK

## Dependency maintenance

Use Java 17 and the wrapper. Keep the same JDK build, source tree and
`releaseVersion` for both runs. The first run populates the Gradle cache.

```sh
./gradlew clean build shadowJar --no-build-cache
sha256sum build/libs/*.jar > .gradle/sdk.sha256
./gradlew --offline clean build shadowJar --no-build-cache
sha256sum -c .gradle/sdk.sha256
```

On Windows use `Get-FileHash build/libs/*.jar` after each run. Compare each
JAR with its own previous digest. These locks apply to this build. Consumers
of the Maven publication resolve their own graph.

For an intentional dependency change, inspect the affected configurations
with `./gradlew dependencyInsight --dependency s3 --configuration runtimeClasspath`
and repeat for `compileClasspath`. The S3 NIO provider currently brings in
the AWS BOM at 2.31.40 at runtime while compilation uses 2.25.0.

```sh
./gradlew dependencies --write-locks --write-verification-metadata sha256 --no-configuration-cache
```

Review both lockfiles and the XML diff, including plugin artifacts and
transitive changes. The settings lock records the local version catalog.
Generated hashes reflect downloaded files. Check new hashes against trusted
publisher information, investigate changed hashes for existing versions and
remove obsolete entries. Repeat both builds without write flags. Never
regenerate metadata just to clear a verification failure.

## Review

Start with the [central contribution guide](https://github.com/USACE-Cloud-Compute/cc-standards/blob/cc50e8b/CONTRIBUTING.md)
and the [SDK review notes](standards.md). The central process is proposed.
Describe the affected jobs, public API, payload keys, paths and migration impact.
Use synthetic fixtures, update the changelog and include reproduction instructions.

Run `./gradlew clean build shadowJar` on Java 17. For storage changes also run
`./gradlew storageTest` with Docker. Report each backend separately. Include
the API comparison and any downstream test results. Keep release automation,
dependency changes and behavior changes separately reviewable. Request two
reviewers for SDK changes under the proposed process. Confirm actual branch
rules with maintainers before relying on enforcement.
