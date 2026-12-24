# GOAL — Refresh the build toolchain and libraries

## Goal
- Goal ID: 20261224-dependency-refresh
- Outcome: Both apps build with current Gradle, Android Gradle plugin, Kotlin, and libraries on Java 25 LTS, and the website builds on Node.js 26 LTS, with no change to what users see: the same application IDs, permissions, components, minSdk 28, and targetSdk 35.
- Done when: the Full verification command exits 0, and the release APKs' package, permissions, SDK versions, and exported components match those built from the baseline commit.
- Goal status: executing
- Goal status meaning: drafting | approved | executing | blocked-on-human | in-review | awaiting-acceptance | completed | abandoned
- Last completed phase: phase-0001

## Execution
- Execution mode: delegated
- Planner tier: Claude Opus 5.6 (plans, compares the APKs with the baseline, reviews, accepts for the user)
- Executor tier: claude --model opus --effort medium via the herdr-subagent skill
- Full verification: export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=$HOME/.sdkman/candidates/java/current && ./gradlew --console=plain assembleDebug testDebugUnitTest assembleRelease && [ "$(grep -h 'minSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "minSdk=28" ] && [ "$(grep -h 'targetSdk = ' app/build.gradle.kts companion/build.gradle.kts | sort -u | tr -d ' ')" = "targetSdk=35" ] && (cd site && npm ci --no-audit --no-fund && npm run build)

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
- [needs-human — reason: release notes change background work and TLS, please accept or reject both: (1) WorkManager 2.11.1 treats a CONNECTED constraint as unmet while Android 15+ blocks the app's network, so WebhookWorker.kt:131 jobs wait instead of running and failing; (2) OkHttp 5.5.1 rejects certificate chains containing 8 blocklisted eMudhra intermediates even after the app's own trust check in Tls.kt:43-50, and 5.x prefers its own cipher order. May phase-0002 keep work 2.12.0 and go on to okhttp 5.5.1?] phase-0002 — Update the libraries
- [todo] phase-0003 — Build on Java 25 LTS
- [todo] phase-0004 — Update the website build to Node.js 26 LTS

## Handoff
- Current position: phase-0002 blocked before sub-task 3
- Next role: planner
- Next action: resolve phase-0002 blocker
- Last verified evidence: phase-0001 Verify block exit 0 (95 unit tests, debug and release builds)
- Blockers: release notes change background work and TLS, please accept or reject both: (1) WorkManager 2.11.1 treats a CONNECTED constraint as unmet while Android 15+ blocks the app's network, so WebhookWorker.kt:131 jobs wait instead of running and failing; (2) OkHttp 5.5.1 rejects certificate chains containing 8 blocklisted eMudhra intermediates even after the app's own trust check in Tls.kt:43-50, and 5.x prefers its own cipher order. May phase-0002 keep work 2.12.0 and go on to okhttp 5.5.1?

## Review
- Reviewed by: none
- Verification result: none
- Diff reviewed: none
- Findings: none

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
