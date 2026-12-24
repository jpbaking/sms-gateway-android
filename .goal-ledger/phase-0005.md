# phase-0005 — Cover the companion's certificate pinning with tests

- Status: ongoing
- Owner: executor
- Depends on: phase-0002
- Goal: Unit tests prove that pinning accepts only the pinned certificate, with OkHttp 5.
- Done when: the Verify block exits 0
- Pattern to follow: companion/src/test/java/io/github/jpbaking/smsgateway/companion/GatewayClientTest.kt

## Context
The planner found at the phase-0002 review that Tls.kt has no test for real TLS connections, and OkHttp moved a major version under it.
MockWebServer can serve HTTPS with certificates made by HeldCertificate from com.squareup.okhttp3:okhttp-tls (same version as okhttp, test scope only).
Server URLs must use a host name that is not in the certificate in at least one case, because pinning is meant to work for any host name or IP.

## Scope
- In: gradle/libs.versions.toml, companion/build.gradle.kts (test dependencies only), companion/src/test/
- Out: companion/src/main/, app/

## Sub-tasks
1. [ongoing] Add okhttp-tls as a testImplementation dependency of the companion — done when: `./gradlew :companion:dependencies --configuration releaseRuntimeClasspath` does not list it
2. [todo] Write TlsPinningTest.kt with these cases, each making a real HTTPS request through a client built with Tls.apply: the pinned self-signed certificate is accepted; it is accepted when the host name does not match the certificate; a different self-signed certificate is refused; an unpinned client refuses a self-signed certificate; a certificate signed by the same test CA but with another fingerprint is refused — done when: `./gradlew :companion:testDebugUnitTest` passes and each refused case asserts an SSL exception, not just any failure
3. [todo] Prove the tests can fail: temporarily make PinnedTrustManager accept everything, run them, record which fail, and undo it — done when: Evidence names at least the two refused-certificate tests, and `git diff -- companion/src/main` is empty

## Verify
```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=$HOME/.sdkman/candidates/java/current && ./gradlew --console=plain :companion:testDebugUnitTest :companion:assembleRelease && git diff --exit-code HEAD -- companion/src/main app
```

## Escalate when
- a case that must be refused is accepted → stop, set Status: needs-human — reason: the case

## Log
- (append-only, one line per event)

## Evidence
- (append-only: command → observed result)
