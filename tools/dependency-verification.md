# Dependency verification and upgrades (issue #34)

Baseline: Switchyard commit d61ab6b, reviewed December 27, 2026 (US Central).
This is a deliberately limited supply-chain hardening change: no dependency
versions, repositories, SDK levels, signing or release behavior changed.
No Gradle build, artifact downloads, dependency bot, or complete dependency
verification inventory was performed as part of this change.

## Verified wrapper distribution

The checked-in wrapper still downloads the official binary-only Gradle 8.14.3
distribution. The separately published [Gradle release checksums](https://gradle.org/release-checksums/)
give:

| File | Expected SHA-256 |
| --- | --- |
| gradle-8.14.3-bin.zip | `bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531` |
| gradle-wrapper.jar for 8.14.3 | `7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172` |

The repository blob for `android/gradle/wrapper/gradle-wrapper.jar` at the
baseline was hashed read-only and matched the official wrapper digest. The
existing hosted CI wrapper-validation action independently checks the
wrapper JAR. The new `distributionSha256Sum` in
`android/gradle/wrapper/gradle-wrapper.properties` additionally pins the ZIP
to the official digest. It verifies fresh distribution downloads; it does
not attest to a previously installed distribution or the Gradle dependency
cache. No ZIP was fetched or executed. See the
[Gradle Wrapper verification documentation](https://docs.gradle.org/current/userguide/gradle_wrapper.html#sec:verification).

A reviewer can rehash the tracked wrapper without running it:

```sh
git show HEAD:android/gradle/wrapper/gradle-wrapper.jar | sha256sum
```

When changing the wrapper, obtain the new distribution and JAR checksums
from the same official release page, review the wrapper scripts and JAR
changes, and repeat verification in a fresh, isolated Gradle user home.
The checksum must change with the selected distribution. Do not calculate
the expected hash from an unverified downloaded ZIP.

## Declared dependencies and stable upstream versions

These versions are declarations from `android/build.gradle.kts`,
`android/app/build.gradle.kts` and the wrapper properties, not a resolved
dependency tree. The upstream stable releases below were checked against
the maintainers' release pages on the review date, not evaluated by installing
them. Stable does not imply compatible with the current SDK, Kotlin or AGP.

| Component | Declared | Current upstream stable | Scope |
| --- | --- | --- | --- |
| [Gradle](https://gradle.org/release-checksums/) | 8.14.3 | 9.9.4 (8.14 maintenance: 8.14.9) | build |
| [Android Gradle Plugin](https://developer.android.com/build/releases/agp-9-5-0-release-notes) | 8.7.3 | 9.5.3 | build |
| [Kotlin Gradle plugin](https://kotlinlang.org/docs/releases.html) | 2.0.21 | 2.5.0 | build, implicit stdlib dependency |
| [AndroidX SwipeRefreshLayout](https://developer.android.com/jetpack/androidx/releases/swiperefreshlayout) | 1.1.0 | 1.2.0 | app |
| [AndroidX Core](https://developer.android.com/jetpack/androidx/releases/core) | 1.1.0 | 1.20.0 | GitHub app direct; may be store transitive |
| [AndroidX WebKit](https://developer.android.com/jetpack/androidx/releases/webkit) | 1.14.0 | 1.18.0 | app |
| [AndroidX Test runner](https://developer.android.com/jetpack/androidx/releases/test) | 1.6.2 | 1.7.0 | instrumentation |
| [AndroidX Test ext:junit](https://developer.android.com/jetpack/androidx/releases/test) | 1.2.1 | 1.3.0 | instrumentation |
| [AndroidX UI Automator](https://developer.android.com/jetpack/androidx/releases/test-uiautomator) | 2.3.0 | 2.4.1 | instrumentation |
| [JUnit 4](https://github.com/junit-team/junit4/releases/tag/r4.13.2) | 4.13.2 | 4.13.2 | JVM test |
| [JSON-java](https://github.com/stleary/JSON-java/releases/tag/20261213) | 20240303 | 20261213 | JVM test |

The app uses JDK/JVM 17, minSdk 29, compileSdk 35 and targetSdk 34. The
current Kotlin plugin is outside its published fully supported combination
with this AGP and wrapper; successful builds alone do not establish that
the combination is supported.

## Offline resolved release-runtime audit

Follow-up: exact Switchyard commit
`ab4a293e4ce8423d420c483ffa14d2d0bd5dfada`, reviewed December 27, 2026
(US Central). Two sequential dependency graph queries succeeded (19 seconds
each) using the already installed Gradle 8.14.3 and JDK 17/Android SDK,
with signing environment variables unset. No wrapper download,
APK assembly, signing, test execution or publication. Only the following
task paths ran, offline, no persistent daemon, one worker:

```sh
gradle --offline --no-daemon --max-workers=1 :app:dependencies --configuration releaseRuntimeClasspath
gradle --offline --no-daemon --max-workers=1 -Pfdroid=true :app:dependencies --configuration fdroidReleaseRuntimeClasspath
```

Both graphs selected the same **15 component coordinates**, including
Core 1.1.0 in F-Droid transitively through SwipeRefreshLayout and WebKit.
Annotation requests at 1.0.0/1.1.0 resolved to 1.8.1; Kotlin stdlib 1.7.10
requests resolved to 2.0.21. There were no unresolved entries. The
following identifies the exact resolved components and artifact kinds
observed in the matching cache entries (not a packaged APK inventory).
Every inspected version-specific POM declared Apache-2.0; WebKit's
Chromium interfaces carry the additional BSD 3-Clause notice.

| Resolved coordinate | Cached binary kind |
| --- | --- |
| org.jetbrains.kotlin:kotlin-stdlib:2.0.21 | JAR |
| org.jetbrains:annotations:13.0 | JAR |
| androidx.swiperefreshlayout:swiperefreshlayout:1.1.0 | AAR |
| androidx.annotation:annotation:1.8.1 | Metadata; resolves annotation-jvm below |
| androidx.annotation:annotation-jvm:1.8.1 | JAR |
| androidx.core:core:1.1.0 | AAR |
| androidx.lifecycle:lifecycle-runtime:2.0.0 | AAR |
| androidx.lifecycle:lifecycle-common:2.0.0 | JAR |
| androidx.arch.core:core-common:2.0.0 | JAR |
| androidx.versionedparcelable:versionedparcelable:1.1.0 | AAR |
| androidx.collection:collection:1.0.0 | JAR |
| androidx.interpolator:interpolator:1.0.0 | AAR |
| androidx.webkit:webkit:1.14.0 | AAR |
| androidx.annotation:annotation-experimental:1.4.1 | AAR |
| org.jspecify:jspecify:1.0.0 | JAR |

The exact cache paths contained 14 binaries (7 JARs and 7 AARs), 15 POMs
and 6 Gradle module metadata files. Their bytes were hashed read-only as
observations; **none of those 35 local-file hashes are independently
verified expected values**. Official SHA-256 text endpoints for selected
Maven Central and Google Maven artifacts were attempted via public source
lookup but did not return retrievable digest values. No external artifact
or checksum file was downloaded on the build host. We do not turn
cached hashes, hash-named directories, or hashes inside cached module
metadata into a trusted verification baseline. The previously verified
official distribution/JAR checksums are still the only independently
verified checksum values in this repository.

License evidence: exact cached POM declarations supplemented by the
[AndroidX source license](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt),
[Kotlin 2.0.21 license](https://github.com/JetBrains/kotlin/blob/v2.0.21/license/LICENSE.txt),
[Central Kotlin 2.0.21 metadata](https://central.sonatype.com/artifact/org.jetbrains.kotlin/kotlin-stdlib/2.0.21),
[JetBrains annotations license](https://github.com/JetBrains/java-annotations/blob/master/LICENSE.txt),
and [JSpecify 1.0.0 license](https://github.com/jspecify/jspecify/blob/v1.0.0/LICENSE).
The cached WebKit AAR contains a bundled Apache license and its nested
classes.jar contains Chromium boundary interface classes; retain the
separate BSD notice. The POMs and archives are not independently
authenticated. This audit supplies exact graph/version evidence, not
a claim of verified bytes, final APK license completeness or a
vulnerability scan. Debug/test/plugin/lint/classifier graphs and
actual packaged notices remain unaudited. Both Gradle graph queries
also warned about deprecated features incompatible with Gradle 9.0;
do not infer a supported major upgrade.

## Proposed sequence (separate, reviewed changes)

1. **Establish the current dependency baseline first.** Complete the
   exact artifact verification procedure below before mixing broad upgrades
   with the active Android feature changes. Do not move source sets or
   change compiler flags at the same time as an unrelated fix.
2. **Modernize the build chain as a coherent unit.** A plausible incremental
   candidate is AGP 8.13.2, Kotlin 2.3.21, Gradle 8.14.9 and JDK 17, retaining
   minSdk 29, compileSdk 35 and targetSdk 34. This satisfies the published
   [AGP 8.13 compatibility](https://developer.android.com/build/releases/agp-8-13-0-release-notes)
   and [Kotlin Gradle plugin compatibility](https://kotlinlang.org/docs/gradle-configure-project.html)
   guidance (AGP 8.13.2 also adds Kotlin 2.3 R8 support).
   It is a candidate, not a tested configuration. Verify release/debug
   dependency graphs, compilation, tests, lint, and packaging. Gradle
   8.14.9 requires its own verified ZIP and wrapper JAR checksums.
3. **Update app libraries one at a time.** SwipeRefreshLayout 1.2.0 changes
   touch interception; verify refresh, scroll, zoom and fullscreen. WebKit
   1.18.0 requires checking release notes, AAR metadata, feature detection,
   profile isolation, request routing, service workers, notifications and
   behavior with old/new installed WebViews. The AndroidX WebKit library
   is distinct from Android System WebView, whose security updates depend
   on the phone. Core 1.20.0 may need a higher compile SDK or build-tool /
   Kotlin metadata version; inspect the actual AAR requirements and its
   resolved transitive dependencies before selecting any version. Do not
   suppress AAR metadata or lint incompatibility checks. Reconcile each
   dependency and notice after its independent gate.
4. **Update test tools as a separate batch.** Runner 1.7.0 and ext:junit
   1.3.0 are candidates; UI Automator 2.4.1 has substantially different
   APIs and must pass instrumentation tests. Keep JUnit 4.13.2. Assess
   JSON-java 20261213 behavior against Android's actual JSON implementation
   and malformed-input fixtures; it is a JVM test stand-in, not an APK
   dependency.
5. **Coordinate major AGP and target changes.** AGP 9.5.3 requires Gradle
   9.6 or later, SDK Build Tools 36.0.0 and JDK 17; it supports up to API 37.
   The AGP 9 line introduces built-in Kotlin, so removal of the old plugin
   declaration and migration of `kotlinOptions` and relevant source sets
   must be coordinated with #40. See
   [AGP 9.5 requirements](https://developer.android.com/build/releases/agp-9-5-0-release-notes),
   [built-in Kotlin migration](https://developer.android.com/build/migrate-to-built-in-kotlin)
   and [Kotlin/D8/R8 compatibility](https://developer.android.com/build/kotlin-support).
   Re-evaluate the latest supported Kotlin and Gradle pair together, not
   blindly based on their independent latest releases. Raising compileSdk
   does not require raising targetSdk at the same time. Any target change
   (including edge-to-edge and other platform behavior changes tracked in
   #28/#29) needs explicit app-device testing. Do not silently change
   targetSdk just to adopt new dependencies.

## Establish strict dependency verification

This is an outstanding task, not an implemented claim. Follow
[Gradle's dependency verification guidance](https://docs.gradle.org/current/userguide/securing_dependencies.html).
Initial generated metadata records artifacts from the current repository or
cache; compromised bytes would be recorded just as readily as legitimate
ones. Do not use that as the sole evidence of trust.

1. Use an explicitly approved isolated build environment with a fresh
   Gradle user home, no signing keys, GitHub tokens, release jobs, or
   workstation access. First verify the wrapper. Resolve only the existing
   Google Maven, Maven Central and Gradle Plugin Portal dependencies; keep
   the existing FAIL_ON_PROJECT_REPOS restriction. Record the exact
   debug/release runtime and compile graphs, JVM and instrumentation test
   classpaths, plugin/buildscript and lint dependencies, tool artifacts
   (including platform-specific classifiers), plus each source repository.
   Record both distribution configurations separately from the Android
   project, when permitted (these are graph queries, not release signing):

   ```sh
   ./gradlew :app:dependencies --configuration debugRuntimeClasspath
   ./gradlew :app:dependencies --configuration releaseRuntimeClasspath
   ./gradlew :app:dependencyInsight --dependency androidx.core:core --configuration releaseRuntimeClasspath
   ./gradlew -Pfdroid=true :app:dependencies --configuration fdroidDebugRuntimeClasspath
   ./gradlew -Pfdroid=true :app:dependencies --configuration fdroidReleaseRuntimeClasspath
   ./gradlew -Pfdroid=true :app:dependencyInsight --dependency androidx.core:core --configuration fdroidReleaseRuntimeClasspath
   ```

   Also record corresponding compile, unit-test, instrumentation and lint
   configurations for each variant.
2. In the isolated environment, generate a **candidate** SHA-256 verification
   file with `./gradlew --write-verification-metadata sha256` and collect
   artifacts from the actual debug, unit, lint and instrumentation build
   task paths for both the default GitHub and opt-in F-Droid variants. Include release configuration artifacts without performing
   release signing. Gradle may not see every artifact until task execution,
   and different runner platforms may resolve different classifiers.
   Cover POM/.module metadata as well as binaries and all plugins. Keep the
   generated file out of the trusted baseline until the audit is complete.
3. Check each expected hash against an independent upstream publication
   or verified artifact/signature from the publisher. Where a publisher
   offers signatures, verify that the signing key belongs to the publisher
   through an independent source, scope trust to exact artifacts, and retain
   reviewed SHA-256 checksums with documented provenance. If official hashes
   or other independent provenance cannot be established, flag that artifact;
   obtain explicit review before trusting it. A repeated fetch from the same
   unverified source is not independent verification. Do not add broad
   trusted groups, ignored-signature exceptions, guessed checksums, or accept
   a mismatched artifact merely to satisfy a build.
4. Commit the reviewed `android/gradle/verification-metadata.xml` with
   metadata verification enabled and strict failure behavior (optionally
   record reviewed dependency lockfiles as a separate, reproducibility
   measure). Normal CI and developer builds must not bootstrap metadata or
   run in lenient/off mode. A clean isolated CI build must pass across the
   actual task paths; a synthetic test with an incorrect checksum and
   missing dependency entry must fail before unverified code runs. Update
   only the audited entries on subsequent dependency changes.
5. Review the actual default `releaseRuntimeClasspath` and opt-in
   `fdroidReleaseRuntimeClasspath` plus each packaged APK/license material.
   Record resolved components/versions, their exact licenses and required
   notices, and compare with [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
   Keep build-only and instrumentation/JVM test dependencies distinct
   from the production APK. The current notice correction records direct
   declarations and the implicit Kotlin standard library, not a complete
   transitive inventory. Retain the Chromium BSD notice for WebKit.
   Audit dependencies for known vulnerabilities separately: checksum
   verification proves integrity against a trusted baseline, not safety
   of the code itself.

The follow-up audit above resolves both release-runtime graphs, but no
dependency-artifact expected hashes beyond the checked-in wrapper JAR and
publisher's ZIP hash could be independently verified. The full dependency
verification metadata therefore remains incomplete, and no fabricated or
automatically trusted metadata was committed.

## Update review workflow

Prefer small, explicit review changes to the dependencies, their provenance
and notice inventory, with the existing CI gate. Do not auto-merge updates
or grant a bot release/signing permission. No automatic PR generator is
enabled here. If the maintainer later wants automatic update proposals,
[Dependabot's Gradle and GitHub Actions support](https://docs.github.com/en/code-security/reference/supply-chain-security/supported-ecosystems-and-repositories)
can propose manifest/wrapper updates and pinned action references without
adding a repository token; it does not resolve the Gradle verification
metadata automatically. A reviewed missing-hash failure should block
such an update until the new artifact provenance is confirmed.
[Renovate's Gradle support](https://docs.renovatebot.com/modules/manager/gradle/)
can generate verification metadata by executing the wrapper, but would
introduce an additional execution trust boundary and still require manual
provenance review. Do not activate either without an explicit decision
about update volume and review cadence.

## Acceptance status

- [x] Pin the unchanged official Gradle distribution SHA-256.
- [x] Compare the current tracked wrapper JAR SHA-256 with the official release.
- [x] Inventory the declared dependencies and checked upstream versions; record compatibility gates.
- [x] Resolve both exact release-runtime component graphs offline and record cache/license scope.
- [ ] Verify all resolved artifacts and metadata with a reviewed strict baseline and tamper-failure test.
- [ ] Complete compatible stable upgrades with CI and on-device WebView checks.
- [ ] Reconcile complete shipped third-party license/notice inventory.
- [ ] Decide whether automatic update proposals are wanted; not enabled by this change.
