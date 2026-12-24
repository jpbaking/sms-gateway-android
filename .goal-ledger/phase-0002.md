# phase-0002 — Update the libraries

- Status: done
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

Planner decisions after the second escalation (2026-12-24): accepted, the WorkManager 2.11.1 constraint change (a webhook waits while the system blocks the
app's network, instead of failing and re-enqueuing) and the OkHttp 5 TLS changes (blocklist of compromised certificates, OkHttp's cipher order, fast
fallback). Leave isCertificateProblem as it is. The certificate pinning in Tls.kt must stay exactly as strict: only the pinned leaf, or what the system trusts.

## Scope
- In: gradle/libs.versions.toml, app/build.gradle.kts, companion/build.gradle.kts, app/src/, companion/src/
- Out: minSdk, targetSdk, applicationId, permissions, manifests, app/schemas/, .github/, site/, docs/, scripts/

## Sub-tasks
1. [done] In gradle/libs.versions.toml set coreKtx 1.20.0, documentfile 1.1.0 (only if that entry exists), activityCompose 1.13.1, lifecycle 2.11.1, composeBom 2026.12.00, room 2.8.5, work 2.12.0 — done when: `./gradlew assembleDebug testDebugUnitTest` exits 0
2. [done] Set ktor 3.6.3, coroutines 1.11.0, serialization 1.13.0, robolectric 4.18.1 (desugar 2.1.5 and junit 4.13.2 are already current) — done when: `./gradlew assembleDebug testDebugUnitTest` exits 0
3. [done] Set okhttp 5.5.1 and fix the companion's compile errors, keeping the same timeouts, pinning, and event-stream behaviour — done when: `./gradlew :companion:testDebugUnitTest` exits 0
4. [done] Read the release notes for the versions skipped in WorkManager (2.10 to 2.12), lifecycle (2.9 to 2.11), Ktor server CIO (3.3 to 3.6), and OkHttp (4.12 to 5.5), and record in `## Evidence` each behaviour change that touches code in this repo, with the file it touches — done when: Evidence has at least one line per library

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
- sub-task 1: compileSdk set to 37.1 with the block form in both apps; done
- sub-task 2: ktor, coroutines, serialization and robolectric set; no source changes needed; done
- sub-task 4 was read before sub-task 3, while a build ran; two notes met "Escalate when", so stopped before applying okhttp 5.5.1 (sub-task 3 not started)
- planner: accepted both escalated library changes and returned the phase to todo for sub-tasks 3 and 4
- sub-task 3: okhttp set to 5.5.1; it compiled without source changes, so timeouts, Tls.kt and the event-stream code are untouched
- sub-task 4: the release-note evidence recorded before the second escalation covers all four libraries; both escalated notes were accepted by the planner

## Evidence
- (append-only: command → observed result)
- `./gradlew assembleDebug testDebugUnitTest` → exit 1, `:companion:checkDebugAarMetadata`: 6 issues, all Compose 1.13.1 artifacts (animation, foundation, foundation-layout, ui, ui-tooling, ui-tooling-data): "requires ... to compile against version 37.1 or later"; ":companion is currently compiled against android-37.0"
- aar-metadata.properties of ui-android 1.13.0 (BOM 2026.11.01) and 1.13.1 (BOM 2026.12.00) → both minCompileSdk=37, minCompileMinorSdk=1, so going back one BOM does not help
- `sdkmanager --list` → stable platforms android-37.1 and android-37.2 are available; only android-36 and android-37.0 are installed
- New deprecation warnings: VisualTransformation and PasswordVisualTransformation at companion ui/SettingsScreen.kt:191 and :237
- sub-task 1, `./gradlew assembleDebug testDebugUnitTest` → exit 0, BUILD SUCCESSFUL in 21s
- sub-task 2, same command → exit 0, BUILD SUCCESSFUL in 40s; tests app 67, companion 28, 0 failures, 0 errors; app/schemas 5.json checksum unchanged (21d4e65e…)
- WorkManager 2.11.1 (ESCALATED): "Fix network state constraint from passing while connectivity is blocked on Android 15 and above", and the blocked state now counts for the initial value → app/src/main/java/io/github/jpbaking/smsgateway/webhook/WebhookWorker.kt:131 (NetworkType.CONNECTED). By the notes, a webhook job then waits while the network is blocked instead of running, failing and re-enqueuing itself. The app's own maximum retry age still counts that waiting time
- WorkManager 2.11.2: periodic work that fails with an uncaught exception is rescheduled → app/src/main/java/io/github/jpbaking/smsgateway/maintenance/CleanupWorker.kt:65 (daily cleanup)
- WorkManager 2.12.0: the default configuration uses Dispatchers.Default instead of its own thread pool → both workers use that configuration but do their work in withContext(Dispatchers.IO); a fix for retried work failing to schedule does not apply, because neither worker returns Result.retry()
- WorkManager 2.11.0: "Fix foreground service stopping when there are pending commands" is about WorkManager's own service; GatewayService is a separate service and no worker calls setForeground
- lifecycle 2.10 and 2.11: no behaviour change found that touches this repo. 2.11 needs Compose UI 1.7.0+ for LocalLifecycleOwner (app/src/main/java/io/github/jpbaking/smsgateway/ui/StatusScreen.kt:59, met by Compose 1.13.1); no note changes ProcessLifecycleOwner or repeatOnLifecycle (companion/src/main/java/io/github/jpbaking/smsgateway/companion/CompanionApp.kt:34)
- Ktor 3.4 to 3.6, CIO server (app/src/main/java/io/github/jpbaking/smsgateway/server/GatewayServer.kt:59): fixes for a request handler leaking on idle timeout (KTOR-9761) or on a half-closed idle connection after a response of 1 MB or more (KTOR-9741), a keep-alive hang when a response fails before any bytes (KTOR-10037), and accept/writer busy loops (KTOR-9992, KTOR-9959)
- Ktor 3.6.0: ktor-io writer ignored autoFlush (KTOR-9640) → app/src/main/java/io/github/jpbaking/smsgateway/server/GatewayServer.kt:188 and server/EventStream.kt; the stream calls flush() itself after each write. Not tested on a device
- OkHttp 5.5.1 (ESCALATED): connections whose chain contains one of 8 blocked eMudhra certificates fail. Source of 5.5.1, ConnectPlan.kt:388: the check runs after the hostname check, for every TLS connection, custom trust managers included → companion/src/main/java/io/github/jpbaking/smsgateway/companion/api/Tls.kt:43-50 and api/GatewayClient.kt:195. A pinned self-signed certificate is unaffected unless it is itself on the list. The error text has no "certificate", so isCertificateProblem (GatewayClient.kt:50) would not report it as a certificate problem
- OkHttp 5.0 (ESCALATED): prefers its own TLS cipher order over the platform's → all companion HTTPS calls, companion/src/main/java/io/github/jpbaking/smsgateway/companion/api/GatewayClient.kt
- OkHttp 5.5.0: the default hostname verifier rejects hosts that fail IP canonicalization → companion/src/main/java/io/github/jpbaking/smsgateway/companion/api/Tls.kt:43 (unpinned case uses the default verifier); a URL OkHttp has parsed should already have a canonical host
- OkHttp 5.0: fast fallback (IPv4 and IPv6 raced at TCP level) is on by default, `fastFallback(false)` restores 4.x → companion/src/main/java/io/github/jpbaking/smsgateway/companion/api/GatewayClient.kt. 5.5.0 also fixes request-body timeouts that were not applied correctly
- okhttp-sse 5.5.1 source, RealEventSource.kt: still no automatic retry, still cancels only the full-call timeout, and a cancelled source now reports onFailure("canceled") → companion/src/main/java/io/github/jpbaking/smsgateway/companion/api/GatewayClient.kt events(); awaitClose has already ended that flow
- sub-task 3, `./gradlew :companion:testDebugUnitTest` → exit 0, BUILD SUCCESSFUL in 9s; `git diff` shows no change under companion/src
- New warnings with okhttp 5: UNNECESSARY_SAFE_CALL at companion api/GatewayClient.kt:143 and :151, because Response.body is no longer nullable; harmless, left as is
- Verify block, run as one chain (GRADLE_OPTS="-Dorg.gradle.parallel=true -Dorg.gradle.warning.mode=all" in the environment) → exit 0, BUILD SUCCESSFUL in 14s, 72 tasks executed and 131 up to date; tests app 67, companion 28, 0 failed, 0 errors, 0 skipped
- app/schemas 5.json checksum → 21d4e65e…, unchanged (the folder is untracked, so the git diff in Verify cannot see a change)
- aapt2 on both release APKs → minSdkVersion 28, targetSdkVersion 35, compileSdkVersion 37. The companion's existing androidx.startup provider now also runs okhttp3.internal.platform.PlatformInitializer
