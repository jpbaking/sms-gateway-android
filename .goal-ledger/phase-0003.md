# phase-0003 — Build on Java 25 LTS

- Status: needs-human — reason: actionlint reports an error that already exists on the baseline commit ba922c3: .github/workflows/release.yml:66:9: shellcheck SC2035:info:10:23: Use ./*glob* or -- *glob* so names with dashes won't become options. It comes from `sha256sum *.apk`. May the executor change it to `sha256sum -- *.apk`, or should Verify ignore SC2035?
- Owner: executor
- Depends on: phase-0002
- Goal: Local and CI builds run on Java 25 LTS and still produce Java 17 bytecode.
- Done when: the Verify block exits 0
- Pattern to follow: none

## Context
Java 25 is the current LTS. The apps keep Java 17 as sourceCompatibility and targetCompatibility: that is what goes into the APK, and
raising it gains nothing. Only the JDK that runs Gradle, the compilers, and the unit tests changes.

## Scope
- In: app/build.gradle.kts, companion/build.gradle.kts, .github/workflows/ci.yml, .github/workflows/release.yml, CONTRIBUTING.md, README.md
- Out: compileOptions values, minSdk, targetSdk, site/, docs/, app/src/, companion/src/

## Sub-tasks
1. [done] Change `jvmToolchain(17)` to `jvmToolchain(25)` in both module build files and make the Kotlin JVM target stay 17 explicitly — done when: `javap -v` on one compiled class of each app prints `major version: 61`
2. [done] Change `java-version: 17` to `java-version: 25` in ci.yml and release.yml — done when: `grep -rn 'java-version' .github/workflows` shows only 25
3. [done] Update every statement in CONTRIBUTING.md and README.md that names the JDK needed to build — done when: `grep -niE 'jdk|java 1?7|java-17' CONTRIBUTING.md README.md` shows no 17 as a requirement

## Verify
```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=$HOME/.sdkman/candidates/java/current && ./gradlew --console=plain clean assembleDebug testDebugUnitTest assembleRelease && ! grep -rn 'java-version: 17' .github/workflows && docker run --rm -v "$PWD:/repo" --workdir /repo rhysd/actionlint:latest .github/workflows/ci.yml .github/workflows/release.yml
```

## Escalate when
- a unit test fails on Java 25 but passes on Java 17 → stop, set Status: needs-human — reason: the test and the error
- Gradle, AGP, or KSP refuses Java 25 → stop, set Status: needs-human — reason: the exact message
- actionlint reports an error that already exists on the baseline commit → stop, set Status: needs-human — reason: the exact message

## Log
- (append-only, one line per event)
- sub-task 1: jvmToolchain(25) and an explicit Kotlin jvmTarget of 17 in both modules; compileOptions untouched
- sub-task 2: java-version 25 in ci.yml (two jobs) and release.yml
- sub-task 3: CONTRIBUTING.md:13 names JDK 25; it no longer says Android Studio installs the JDK, only that it can download it. README.md names no JDK
- Verify: builds and tests passed, then actionlint failed on a line this phase did not change; the baseline has the same error, so escalated

## Evidence
- (append-only: command → observed result)
- `./gradlew assembleDebug` with JAVA_HOME on Java 25 → exit 0
- `javap -v` on every Kotlin class after Verify's clean build → only `major version: 61`: app 278 debug and 278 release, companion 142 debug and 142 release
- `grep -rn 'java-version' .github/workflows` → only 25 (release.yml:21, ci.yml:20, ci.yml:61)
- `grep -niE 'jdk|java 1?7|java-17' CONTRIBUTING.md README.md` → only CONTRIBUTING.md:13, "JDK 25"
- Verify block (GRADLE_OPTS="-Dorg.gradle.parallel=true -Dorg.gradle.warning.mode=all" in the environment) → exit 1. Gradle part: BUILD SUCCESSFUL in 20s, 203 tasks executed; tests app 67, companion 28, 0 failed, 0 errors, 0 skipped. actionlint part: release.yml:66:9 SC2035
- actionlint 1.7.12 on ci.yml and release.yml from baseline ba922c3 → exit 1, the same single error
- app/schemas 5.json checksum unchanged (21d4e65e…)
