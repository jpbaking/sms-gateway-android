# phase-0001 — Move to Gradle 9.9, Android Gradle plugin 9.5, and Kotlin 2.5

- Status: done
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
1. [done] Update the wrapper with `./gradlew wrapper --gradle-version 9.9.4 --distribution-type bin`, run twice so the wrapper jar and scripts are refreshed too — done when: `./gradlew --version` prints Gradle 9.9.4
2. [done] In gradle/libs.versions.toml set agp to 9.5.3, kotlin to 2.5.0, and ksp to 2.3.16; remove the kotlin-android plugin entry and every use of it in the three build.gradle.kts files — done when: `grep -rn 'kotlin.android\|kotlin-android' --include='*.kts' --include='*.toml' .` finds only the kotlinx-coroutines-android library
3. [done] Set compileSdk to 37 in app/build.gradle.kts and companion/build.gradle.kts — done when: both files say `compileSdk = 37`
4. [done] Fix build script and Kotlin compile errors caused by the new versions, without changing behaviour — done when: `./gradlew assembleDebug` exits 0
5. [done] Record in `## Evidence` the Kotlin compiler version actually used for :app (for example from `./gradlew :app:dependencies --configuration kotlinCompilerPluginClasspathDebug` or a --info compile log), and every new warning about a deprecated API or Gradle property — done when: Evidence names version 2.5.0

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
- begin marker was committed just after the first wrapper run instead of before it (a shell error skipped it); that commit holds ledger files only
- sub-task 1: wrapper properties moved to 9.9.4; the second run failed because AGP 8.13 cannot load on Gradle 9.6+, so it was repeated after the sub-task 2 edits and then refreshed the jar and both scripts
- sub-task 2: versions set, kotlin-android plugin entry and its three uses removed (a sed slip on the ksp plugin entry was corrected before any build)
- sub-task 3: compileSdk 36 -> 37 in both apps
- sub-task 4: no source or further build script fixes were needed
- sub-task 5: compiler version and warnings recorded
- app/schemas/ was already untracked before this phase started; left untouched and not committed

## Evidence
- (append-only: command → observed result)
- `./gradlew --version` → Gradle 9.9.4; gradle-wrapper.jar, gradle-wrapper.properties, gradlew, gradlew.bat changed
- `grep -rn 'kotlin.android\|kotlin-android' --include='*.kts' --include='*.toml' .` → no matches (the coroutines library is spelled kotlinx-coroutines-android / kotlinx.coroutines.android, which this pattern does not match)
- `grep -n compileSdk` → `compileSdk = 37` at app/build.gradle.kts:18 and companion/build.gradle.kts:17
- `./gradlew assembleDebug` (with --parallel --warning-mode all) → exit 0, BUILD SUCCESSFUL in 27s, 79 tasks executed
- `./gradlew :app:dependencies --configuration kotlinBuildToolsApiClasspath` → kotlin-build-tools-impl 2.5.0 → kotlin-compiler-embeddable 2.5.0; kotlinCompilerPluginClasspathDebug → compose and serialization compiler plugins 2.5.0. Kotlin compiler used for :app is 2.5.0
- Warnings with `--warning-mode all`: none about a deprecated API or Gradle property. Kotlin compiler warnings that are not deprecations: RETURN_VALUE_NOT_USED(_COERCION) for runCatching in CellularAddresses.kt, GatewayServer.kt, TlsFrontend.kt, NetworkWatcher.kt, ApiKeysSection.kt, WebhookDispatcher.kt; SENSELESS_COMPARISON at GatewayService.kt:90; UNUSED_EXPRESSION at TlsTest.kt:109. Not compared with the baseline build, so some may be old
- Verify block (run as written, with GRADLE_OPTS="-Dorg.gradle.parallel=true -Dorg.gradle.warning.mode=all" in the environment) → exit 0, BUILD SUCCESSFUL in 36s; tests: app 67, companion 28, 0 failed, 0 skipped
- `shasum app/schemas/*/*.json` → 5.json 21d4e65e… identical before and after. app/schemas has no tracked files, so the `git diff` in Verify cannot detect a change there; the checksum is the real check
