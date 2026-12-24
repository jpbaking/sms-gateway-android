# GOAL — Refresh the build toolchain and libraries

## Goal
- Goal ID: 20261224-dependency-refresh
- Outcome: Both apps build with current Gradle, Android Gradle plugin, Kotlin, and libraries on Java 25 LTS, and the website builds on Node.js 26 LTS, with no change to what users see: the same application IDs, permissions, components, minSdk 28, and targetSdk 35.
- Done when: the Full verification command exits 0, and the release APKs' package, permissions, SDK versions, and exported components match those built from the baseline commit.
- Goal status: completed
- Goal status meaning: drafting | approved | executing | blocked-on-human | in-review | awaiting-acceptance | completed | abandoned
- Last completed phase: phase-0005

## Execution
- Execution mode: delegated
- Planner tier: Claude Opus 5.6 (plans, compares the APKs with the baseline, reviews, accepts for the user)
- Executor tier: claude --model opus --effort medium via the herdr-subagent skill
- Full verification: export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=$HOME/.sdkman/candidates/java/current && ./gradlew --console=plain assembleDebug testDebugUnitTest && ./gradlew --console=plain :app:assembleRelease :app:testReleaseUnitTest :companion:assembleRelease :companion:testReleaseUnitTest && [ "$(grep -h 'minSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "minSdk=28" ] && [ "$(grep -h 'targetSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "targetSdk=35" ] && (cd site && npm ci --no-audit --no-fund && npm run build)

## Git
- Repository: yes
- Strategy: isolated-branch
- Starting branch: main
- Work branch: goal/20261224-dependency-refresh
- Baseline commit: ba922c3457ec2f5d18bb397ca63ca9e18e59fa25
- Starting upstream at start: origin/main@ba922c3457ec2f5d18bb397ca63ca9e18e59fa25
- Work upstream at start: none

## Phases
- [done] phase-0001 — Move to Gradle 9.9, Android Gradle plugin 9.5, and Kotlin 2.5
- [done] phase-0002 — Update the libraries
- [done] phase-0003 — Build on Java 25 LTS
- [done] phase-0004 — Update the website build to Node.js 26 LTS
- [done] phase-0005 — Cover the companion's certificate pinning with tests

## Handoff
- Current position: completed
- Next role: planner
- Next action: none
- Last verified evidence: Full verification exit 0 on 2026-12-24; release APKs keep package, permissions, SDK versions, and database schema
- Blockers: none

## Review
- Reviewed by: planner (Claude Opus 5.6), 2026-12-24
- Verification result: Full verification exit 0 on Java 25 and Node.js 26, including the release workflow's Gradle command: app 67 and companion 33 tests in debug and release, 0 failed
- Diff reviewed: ba922c3..HEAD, read in full except the lock file and the Gradle wrapper, whose jar checksum matches gradle.org; no file under app/src/main or companion/src/main changed
- Findings: not tested on a phone. An existing bug found on the way (GatewayClient.fetchCertificate, same on okhttp 4.12) is left for the user

## Log
- created ledger with 4 phases (first ledger in this repo)
- user approved Gates A to C on 2026-12-24: everything upgraded to current versions (LTS where one exists), goal branch, pull request, merge by the planner once CI and Gate D pass. No release tag
- user decision 2026-12-24: work from main now, independent of pull request #22 (feat/self-update)
- user requirement 2026-12-24: the supported Android versions must not change: minSdk 28 and targetSdk 35 are fixed values
- this ledger lives in a git worktree of the repo, because the main checkout holds the user's work in progress on feat/self-update
- planner recorded the baseline APKs (package, permissions, SDK versions, components) and delegated phase-0001
- executor finished phase-0001: Verify exit 0, no source changes needed
- planner verified phase-0001: diff read, release APKs compared with the baseline, wrapper jar checksum matches gradle.org; delegated phase-0002. app/schemas stays untracked, as on main
- executor escalated phase-0002: Compose 1.13.1 needs compileSdk 37.1 or later
- planner answered the phase-0002 escalation: compileSdk 37.1
- executor escalated phase-0002 again: sub-tasks 1 and 2 done; WorkManager and OkHttp release notes change background work and TLS
- planner accepted the WorkManager and OkHttp behaviour changes; to be named in the pull request and to the user
- executor finished phase-0002: Verify exit 0, no source changes needed
- planner verified phase-0002: diff read (version numbers and compileSdk only), release APKs keep the same package, permissions, and SDK versions; the component differences are WorkManager dropping its pre-API-23 alarm scheduler, androidx.window's optional libraries, and OkHttp's startup initializer
- planner measured the APKs: about 5.6 MB more code in each app, from the newer Compose libraries (the apps ship unshrunk); to be named to the user
- planner added phase-0005: certificate pinning had no test for a real TLS connection
- delegated phase-0003
- executor escalated phase-0003: builds and tests pass on Java 25, actionlint fails on an error already in the baseline
- planner closed phase-0003 after fixing a lint finding the baseline already had; delegated phase-0004
- executor finished phase-0004: Verify exit 0; heading ids, links and text unchanged, only code highlighting differs
- planner corrected phase-0003: its closing evidence was wrong, release unit tests were missing under Android Gradle plugin 9; fixed, and the release workflow's command added to Full verification
- planner verified phase-0004: diff and evidence read; one JSON sample in docs/webhooks.html is coloured differently by highlight.js 11.13, which is accepted
- delegated phase-0005
- executor finished phase-0005: Verify exit 0, pinning covered by 5 tests; found an older fault in fetchCertificate, see the phase evidence
- planner verified phase-0005 and Gate D passed
- accepted under the approval the user gave on 2026-12-24 (merge by the planner once CI and review pass); the squash merge happens only if pull request CI is green
