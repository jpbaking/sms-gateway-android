# phase-0002 — Update the libraries

- Status: ongoing
- Owner: executor
- Depends on: phase-0001
- Goal: Every library is at its current stable version.
- Done when: the Verify block exits 0
- Pattern to follow: none

## Context
Versions were looked up on 2026-12-24. The AndroidX versions below need at most minSdk 24, so minSdk 28 stays.
Room stays on the 2.x line: Room 3 is a different artifact (androidx.room3) and a migration of its own.
The gateway must keep running in the background for weeks, so WorkManager and lifecycle behaviour matters more than new features.
The companion talks to the gateway with OkHttp, including certificate pinning and server-sent events.

Planner decision after the escalation (2026-12-24): compile against Android 37.1, the lowest version Compose 1.13.1 accepts. Set it in both apps with the
Android Gradle plugin's block form, `compileSdk { version = release(37) { minorApiLevel = 1 } }`. platforms;android-37.1 is installed. CI installs
missing platforms by itself. minSdk 28 and targetSdk 35 stay fixed. The two deprecated Compose classes in SettingsScreen.kt may stay.

## Scope
- In: gradle/libs.versions.toml, app/build.gradle.kts, companion/build.gradle.kts, app/src/, companion/src/
- Out: minSdk, targetSdk, applicationId, permissions, manifests, app/schemas/, .github/, site/, docs/, scripts/

## Sub-tasks
1. [ongoing] In gradle/libs.versions.toml set coreKtx 1.20.0, documentfile 1.1.0 (only if that entry exists), activityCompose 1.13.1, lifecycle 2.11.1, composeBom 2026.12.00, room 2.8.5, work 2.12.0 — done when: `./gradlew assembleDebug testDebugUnitTest` exits 0
2. [todo] Set ktor 3.6.3, coroutines 1.11.0, serialization 1.13.0, robolectric 4.18.1 (desugar 2.1.5 and junit 4.13.2 are already current) — done when: `./gradlew assembleDebug testDebugUnitTest` exits 0
3. [todo] Set okhttp 5.5.1 and fix the companion's compile errors, keeping the same timeouts, pinning, and event-stream behaviour — done when: `./gradlew :companion:testDebugUnitTest` exits 0
4. [todo] Read the release notes for the versions skipped in WorkManager (2.10 to 2.12), lifecycle (2.9 to 2.11), Ktor server CIO (3.3 to 3.6), and OkHttp (4.12 to 5.5), and record in `## Evidence` each behaviour change that touches code in this repo, with the file it touches — done when: Evidence has at least one line per library

## Verify
```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.21.0+9-tem && ./gradlew --console=plain assembleDebug testDebugUnitTest assembleRelease && [ "$(grep -h 'minSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "minSdk=28" ] && [ "$(grep -h 'targetSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "targetSdk=35" ] && git diff --exit-code HEAD -- app/schemas
```

## Escalate when
- a library requires minSdk above 28 → stop, set Status: needs-human — reason: the library and version
- a release note changes how background work, foreground services, TLS, or certificate pinning behaves in this app → stop, set Status: needs-human — reason: the note and the file it touches
- a unit test needs its expected value changed, or a Room schema file changes → stop, set Status: needs-human — reason: the test or file, old and new value

## Log
- (append-only, one line per event)
- sub-task 1: set the six versions that exist in the catalog (there is no documentfile entry); the build failed on the compileSdk requirement, so escalated after one attempt because the phase does not choose a higher compileSdk
- planner: answered the escalation (compileSdk 37.1) and returned the phase to todo

## Evidence
- (append-only: command → observed result)
- `./gradlew assembleDebug testDebugUnitTest` → exit 1, `:companion:checkDebugAarMetadata`: 6 issues, all Compose 1.13.1 artifacts (animation, foundation, foundation-layout, ui, ui-tooling, ui-tooling-data): "requires ... to compile against version 37.1 or later"; ":companion is currently compiled against android-37.0"
- aar-metadata.properties of ui-android 1.13.0 (BOM 2026.11.01) and 1.13.1 (BOM 2026.12.00) → both minCompileSdk=37, minCompileMinorSdk=1, so going back one BOM does not help
- `sdkmanager --list` → stable platforms android-37.1 and android-37.2 are available; only android-36 and android-37.0 are installed
- New deprecation warnings: VisualTransformation and PasswordVisualTransformation at companion ui/SettingsScreen.kt:191 and :237
