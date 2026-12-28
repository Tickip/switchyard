# Third-party notices

This records the declared and resolved release-runtime application dependencies
for both the GitHub and opt-in F-Droid variants, with upstream/license metadata
evidence. The exact offline graph audit at ab4a293 selected the same 15
components in both variants. It does not establish independent artifact
integrity or a complete inventory of either packaged APK; see
[dependency verification](tools/dependency-verification.md).

## AndroidX SwipeRefreshLayout 1.1.0 (Apache License 2.0)

https://developer.android.com/jetpack/androidx/releases/swiperefreshlayout

Copyright The Android Open Source Project. Licensed under the Apache License, Version 2.0:
https://www.apache.org/licenses/LICENSE-2.0

## AndroidX Core 1.1.0 (Apache License 2.0)

https://developer.android.com/jetpack/androidx/releases/core

Copyright The Android Open Source Project. Licensed under Apache License 2.0
(link above). Core is declared explicitly for the GitHub APK's update
FileProvider. The opt-in F-Droid build omits that direct declaration and the
provider, but its release runtime classpath also resolves Core 1.1.0
transitively through SwipeRefreshLayout and WebKit.

## Other resolved AndroidX dependencies (Apache License 2.0)

Both release runtime graphs resolve the following components. Each exact
cached POM declared Apache-2.0, consistent with the
[AndroidX source license](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt).
Copyright The Android Open Source Project; this does not replace the
license/notice review of the actual packaged APK.

- AndroidX Annotation and Annotation JVM 1.8.1 (Annotation selects the JVM artifact)
- AndroidX Annotation Experimental 1.4.1
- AndroidX Lifecycle Runtime and Lifecycle Common 2.0.0
- AndroidX Arch Core Common 2.0.0
- AndroidX VersionedParcelable 1.1.0
- AndroidX Collection 1.0.0
- AndroidX Interpolator 1.0.0

## AndroidX WebKit 1.14.0 (Apache License 2.0)

https://developer.android.com/jetpack/androidx/releases/webkit

Copyright The Android Open Source Project. Licensed under the Apache License, Version 2.0 (link
above). It contains interface classes from Chromium (`org.chromium.support_lib_boundary`), under
the BSD 3-Clause license:

> Copyright The Chromium Authors
>
> Redistribution and use in source and binary forms, with or without modification, are permitted
> provided that the following conditions are met:
>
> - Redistributions of source code must retain the above copyright notice, this list of conditions
>   and the following disclaimer.
> - Redistributions in binary form must reproduce the above copyright notice, this list of
>   conditions and the following disclaimer in the documentation and/or other materials provided
>   with the distribution.
> - Neither the name of Google LLC nor the names of its contributors may be used to endorse or
>   promote products derived from this software without specific prior written permission.
>
> THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND ANY EXPRESS OR
> IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND
> FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
> CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
> DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
> DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER
> IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT
> OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

## Kotlin standard library (Apache License 2.0)

The Kotlin Gradle plugin adds a standard-library dependency by default, using
the plugin version. Both offline release-runtime graphs select 2.0.21;
associated bundled notices in the actual APK still need verification.

https://kotlinlang.org/docs/gradle-configure-project.html#dependency-on-the-standard-library

https://github.com/JetBrains/kotlin/blob/v2.0.21/license/LICENSE.txt

## JetBrains Java annotations 13.0 (Apache License 2.0)

Resolved transitively through Kotlin stdlib 2.0.21. The exact cached POM
declares Apache-2.0, consistent with the upstream license:
https://github.com/JetBrains/java-annotations/blob/master/LICENSE.txt

## JSpecify 1.0.0 (Apache License 2.0)

Resolved transitively through AndroidX WebKit 1.14.0. The versioned upstream
license and exact cached POM declare Apache-2.0:
https://github.com/jspecify/jspecify/blob/v1.0.0/LICENSE

## Build and test dependencies

The Android Gradle plugin and Kotlin Gradle plugin are build tools. JUnit 4,
org.json and AndroidX Test runner, JUnit extension and UI Automator are declared
on test-only configurations, not as production application dependencies. They
are part of the build/test supply chain, not claimed to ship in the app APK.

The Gradle wrapper files under `android/gradle/wrapper/` and `android/gradlew*` are from Gradle,
also under the Apache License, Version 2.0 (https://gradle.org).
