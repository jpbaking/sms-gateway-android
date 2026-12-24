# phase-0003 — Build on Java 25 LTS

- Status: ongoing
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
1. [ongoing] Change `jvmToolchain(17)` to `jvmToolchain(25)` in both module build files and make the Kotlin JVM target stay 17 explicitly — done when: `javap -v` on one compiled class of each app prints `major version: 61`
2. [todo] Change `java-version: 17` to `java-version: 25` in ci.yml and release.yml — done when: `grep -rn 'java-version' .github/workflows` shows only 25
3. [todo] Update every statement in CONTRIBUTING.md and README.md that names the JDK needed to build — done when: `grep -niE 'jdk|java 1?7|java-17' CONTRIBUTING.md README.md` shows no 17 as a requirement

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

## Evidence
- (append-only: command → observed result)
