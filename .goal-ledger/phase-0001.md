# phase-0001 — Move to Gradle 9.9, Android Gradle plugin 9.5, and Kotlin 2.5

- Status: ongoing
- Owner: executor
- Depends on: none
- Goal: Both apps build and pass their tests on the current build toolchain, with library versions unchanged.
- Done when: the Verify block exits 0
- Pattern to follow: none

## Context
Versions were looked up on 2026-12-24. Android Gradle plugin (AGP) 9.5 supports compileSdk up to 37 and needs Gradle 9.6 or newer.
AGP 9 compiles Kotlin itself (built-in Kotlin), so the org.jetbrains.kotlin.android plugin must be removed, not updated:
https://developer.android.com/build/migrate-to-built-in-kotlin
compileSdk only selects the SDK to compile against; newer libraries need 37. It does not change which phones are supported.
The Android SDK is at /opt/homebrew/share/android-commandlinetools and already has platforms;android-37.0 and build-tools;37.0.0.
The missing app/src/main/jniLibs folder (the cloudflared binary) is normal: CI builds it.

## Scope
- In: gradle/, gradlew, gradlew.bat, gradle.properties, build.gradle.kts, settings.gradle.kts, app/build.gradle.kts, companion/build.gradle.kts, app/src/, companion/src/
- Out: minSdk, targetSdk, applicationId, permissions, manifests, app/schemas/, .github/, site/, docs/, scripts/

## Sub-tasks
1. [ongoing] Update the wrapper with `./gradlew wrapper --gradle-version 9.9.4 --distribution-type bin`, run twice so the wrapper jar and scripts are refreshed too — done when: `./gradlew --version` prints Gradle 9.9.4
2. [todo] In gradle/libs.versions.toml set agp to 9.5.3, kotlin to 2.5.0, and ksp to 2.3.16; remove the kotlin-android plugin entry and every use of it in the three build.gradle.kts files — done when: `grep -rn 'kotlin.android\|kotlin-android' --include='*.kts' --include='*.toml' .` finds only the kotlinx-coroutines-android library
3. [todo] Set compileSdk to 37 in app/build.gradle.kts and companion/build.gradle.kts — done when: both files say `compileSdk = 37`
4. [todo] Fix build script and Kotlin compile errors caused by the new versions, without changing behaviour — done when: `./gradlew assembleDebug` exits 0
5. [todo] Record in `## Evidence` the Kotlin compiler version actually used for :app (for example from `./gradlew :app:dependencies --configuration kotlinCompilerPluginClasspathDebug` or a --info compile log), and every new warning about a deprecated API or Gradle property — done when: Evidence names version 2.5.0

## Verify
```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.21.0+9-tem && ./gradlew --console=plain assembleDebug testDebugUnitTest assembleRelease && [ "$(grep -h 'minSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "minSdk=28" ] && [ "$(grep -h 'targetSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "targetSdk=35" ] && git diff --exit-code HEAD -- app/schemas
```

## Escalate when
- anything requires minSdk above 28 or a different targetSdk → stop, set Status: needs-human — reason: what requires it
- the build only works with an opt-out flag such as android.builtInKotlin=false or android.newDsl=false → stop, set Status: needs-human — reason: the flag and the error without it
- a unit test needs its expected value changed, or a Room schema file changes → stop, set Status: needs-human — reason: the test or file, old and new value

## Log
- (append-only, one line per event)

## Evidence
- (append-only: command → observed result)
