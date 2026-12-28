# Third-party notices

This records the application dependencies declared by the current Android build,
with the known upstream licenses. Declared versions can differ from those
selected by Gradle due to transitive dependency resolution. This is not yet a
complete inventory of either packaged APK; see [dependency verification](tools/dependency-verification.md)
for the release-runtime and artifact audit that is still required.

## AndroidX SwipeRefreshLayout 1.1.0 (declared; Apache License 2.0)

https://developer.android.com/jetpack/androidx/releases/swiperefreshlayout

Copyright The Android Open Source Project. Licensed under the Apache License, Version 2.0:
https://www.apache.org/licenses/LICENSE-2.0

## AndroidX Core 1.1.0 (declared for GitHub only; Apache License 2.0)

https://developer.android.com/jetpack/androidx/releases/core

Copyright The Android Open Source Project. Licensed under Apache License 2.0
(link above). Core is declared explicitly for the GitHub APK's update
FileProvider. The opt-in F-Droid build omits that direct declaration and the
provider, but may still resolve Core transitively. Confirm the actual
resolved versions and the licenses of their transitive dependencies in both
the default and store release runtime classpaths.

## AndroidX WebKit 1.14.0 (declared; Apache License 2.0)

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
the plugin version (currently 2.0.21). The actual runtime version and any
associated bundled notices need verification from the resolved release build.

https://kotlinlang.org/docs/gradle-configure-project.html#dependency-on-the-standard-library

https://github.com/JetBrains/kotlin/blob/v2.0.21/license/LICENSE.txt

## Build and test dependencies

The Android Gradle plugin and Kotlin Gradle plugin are build tools. JUnit 4,
org.json and AndroidX Test runner, JUnit extension and UI Automator are declared
on test-only configurations, not as production application dependencies. They
are part of the build/test supply chain, not claimed to ship in the app APK.

The Gradle wrapper files under `android/gradle/wrapper/` and `android/gradlew*` are from Gradle,
also under the Apache License, Version 2.0 (https://gradle.org).
