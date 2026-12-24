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
- [needs-human — reason: composeBom 2026.12.00 (Compose 1.13.1) requires compileSdk 37.1 or later, but both apps compile against 37.0 and only platforms;android-37.0 is installed. Which should be used: compileSdk 37.1 or 37.2 (and may the executor install that SDK platform), or an older composeBom?] phase-0002 — Update the libraries
- [todo] phase-0003 — Build on Java 25 LTS
- [todo] phase-0004 — Update the website build to Node.js 26 LTS

## Handoff
- Current position: phase-0002 blocked in sub-task 1
- Next role: planner
- Next action: resolve phase-0002 blocker
- Last verified evidence: phase-0001 Verify block exit 0 (95 unit tests, debug and release builds)
- Blockers: composeBom 2026.12.00 (Compose 1.13.1) requires compileSdk 37.1 or later, but both apps compile against 37.0 and only platforms;android-37.0 is installed. Which should be used: compileSdk 37.1 or 37.2 (and may the executor install that SDK platform), or an older composeBom?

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
