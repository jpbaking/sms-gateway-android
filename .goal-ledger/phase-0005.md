# phase-0005 — Cover the companion's certificate pinning with tests

- Status: done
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
1. [done] Add okhttp-tls as a testImplementation dependency of the companion — done when: `./gradlew :companion:dependencies --configuration releaseRuntimeClasspath` does not list it
2. [done] Write TlsPinningTest.kt with these cases, each making a real HTTPS request through a client built with Tls.apply: the pinned self-signed certificate is accepted; it is accepted when the host name does not match the certificate; a different self-signed certificate is refused; an unpinned client refuses a self-signed certificate; a certificate signed by the same test CA but with another fingerprint is refused — done when: `./gradlew :companion:testDebugUnitTest` passes and each refused case asserts an SSL exception, not just any failure
3. [done] Prove the tests can fail: temporarily make PinnedTrustManager accept everything, run them, record which fail, and undo it — done when: Evidence names at least the two refused-certificate tests, and `git diff -- companion/src/main` is empty

## Verify
```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=$HOME/.sdkman/candidates/java/current && ./gradlew --console=plain :companion:testDebugUnitTest :companion:assembleRelease && git diff --exit-code HEAD -- companion/src/main app
```

## Escalate when
- a case that must be refused is accepted → stop, set Status: needs-human — reason: the case

## Log
- (append-only, one line per event)
- sub-task 1: okhttp-tls added to the catalog (version of okhttp) and as testImplementation of the companion
- sub-task 2: TlsPinningTest.kt written with the five cases; the first run failed on test setup (localhost also resolved to ::1, and OkHttp returns an empty peerCertificates list for an untrusted chain), fixed on the second
- sub-task 2: refused cases require SSLHandshakeException caused by CertificateException and no request at the server; any SSLException would be too weak, because a failed host name check is one too
- sub-task 3: PinnedTrustManager temporarily accepted everything, then Tls.kt was restored
- extra check outside the sub-tasks: a throwaway test of GatewayClient.fetchCertificate, run on okhttp 5.5.1 and 4.12.0, then deleted and the version restored

## Evidence
- (append-only: command → observed result)
- `./gradlew :companion:dependencies --configuration releaseRuntimeClasspath` → okhttp-tls listed 0 times
- `./gradlew :companion:testDebugUnitTest` → exit 0; TlsPinningTest 5 tests, 0 failures
- Mutation (checkServerTrusted accepts everything) → exit 1; failed: "refuses a different self-signed certificate" and "refuses another certificate from the CA that signed the pinned one". The unpinned case still passes, as it does not use PinnedTrustManager
- `git diff --exit-code -- companion/src/main` after restoring → exit 0
- Verify block → exit 0, BUILD SUCCESSFUL in 17s; companion 33 tests, 0 failures, 0 errors, 0 skipped
- FOUND, not fixed (companion/src/main is out of scope): GatewayClient.fetchCertificate (GatewayClient.kt:188) throws "The gateway didn't present a certificate" for a self-signed certificate in a JVM test, on okhttp 5.5.1 and on 4.12.0 alike, so it is not caused by this goal. OkHttp's Handshake.peerCertificates is empty when the chain does not lead to an issuer the trust manager lists, and InspectOnly lists none. Not tested on Android
