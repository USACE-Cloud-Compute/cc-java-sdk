# Contributing to the Java SDK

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
