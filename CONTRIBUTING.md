# Contributing

Thanks for helping out! Bug reports, fixes and ideas are all welcome.

- **Bugs and ideas:** open an [issue](https://github.com/jpbaking/sms-gateway-android/issues). For bugs,
  include the phone model, Android version, app version (shown at the bottom of the app), and what
  you sent and got back.
- **Security problems:** please use a [private advisory](https://github.com/jpbaking/sms-gateway-android/security/advisories/new),
  not a public issue.

## Development setup

You need **JDK 25** and the **Android SDK**. Android Studio installs the SDK and can download the JDK.

```sh
git clone https://github.com/jpbaking/sms-gateway-android
cd sms-gateway-android
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # unit tests
```

The APK bundles cloudflared for the [Cloudflare Tunnel](docs/tunnel.md) feature. CI builds it from
source; locally it's optional. Without it the app still builds and runs, and the tunnel section says
it isn't available. To include it, install **Go** and the **Android NDK**, then:

```sh
ANDROID_NDK_HOME=/path/to/ndk scripts/build-cloudflared.sh   # writes app/src/main/jniLibs/
```

The cloudflared version is pinned in `scripts/cloudflared-version.txt`.

Debug builds install as a separate app (`io.github.jpbaking.smsgateway.debug`), so they can sit next
to a release build on the same phone. SMS needs a real phone with a SIM. The emulator can fake
incoming SMS, but it can't send real ones.

## How the code is organised

```
app/src/main/java/io/github/jpbaking/smsgateway/
├── GatewayApp.kt        app-wide singletons (database, settings, SMS, webhooks)
├── data/                Room database, DAOs, settings, API keys, SecretBox (Keystore encryption)
├── server/              Ktor HTTP API (GatewayServer), its JSON types (Dto), and the SSE EventStream
├── service/             foreground service that keeps the server alive, boot receiver
├── tunnel/              runs the bundled cloudflared, restarts it on network changes and crashes
├── sms/                 sending per SIM, receiving, sent/delivered callbacks, SIM listing
├── webhook/             webhook dispatch, signing, and the retrying WorkManager worker
├── maintenance/         daily retention purge and database compaction
└── ui/                  Jetpack Compose screens
```

```mermaid
flowchart TB
    subgraph Transport
        server[server/GatewayServer<br/>Ktor CIO]
        future[future: cloud relay client<br/>SSE / WebSocket]:::planned
    end
    subgraph Core
        sender[sms/SmsSender]
        receiver[sms/SmsReceiver<br/>sms/SmsStatusReceiver]
        sims[sms/SimRepository]
        hooks[webhook/WebhookDispatcher<br/>+ WebhookWorker]
        keys[data/ApiKeys]
    end
    db[(Room database)]
    wm[[WorkManager]]

    server --> keys & sender & sims & db
    future -.-> sender & db
    receiver --> db --> hooks --> wm
    sender --> db
    classDef planned stroke-dasharray: 5 5
```

The companion app in `companion/` is a separate Gradle module (`:companion`) and APK: a client
for the gateway's API that runs on another phone. Build it with
`./gradlew :companion:assembleDebug :companion:testDebugUnitTest`.

```
companion/src/main/java/io/github/jpbaking/smsgateway/companion/
├── CompanionApp.kt      app-wide singletons; connects only while the app is visible
├── api/                 OkHttp client for the gateway API and event stream, certificate pinning
├── sync/                in-memory message store, conversation grouping, SIM choice for replies
├── contacts/            contact names and photos, contact search
├── data/                settings (URL, encrypted API key, pinned certificate), read state
└── ui/                  Jetpack Compose screens
```

The SMS, storage and webhook code doesn't know about HTTP, so another transport, such as the planned
cloud relay, can sit next to `GatewayServer` without changing it.

## Guidelines

- **Android 9 (API 28) is the minimum.** Guard newer APIs with `Build.VERSION.SDK_INT` checks.
- **Keep it dependency-light.** Prefer the Android SDK and the libraries already in use (Ktor, Room,
  WorkManager, kotlinx.serialization) over adding new ones.
- **Never store secrets in plaintext.** Use `SecretBox` for values the app must read back, and a hash
  for values it only checks (like API keys).
- **Database changes** need a version bump in `AppDatabase` and a `Migration`, so existing installs
  keep their data.
- **API changes** should stay backwards compatible within `/api/v1`. Update [docs/api.md](docs/api.md)
  in the same pull request.
- **The apps link to the docs.** The **?** buttons open pages in `docs/` by file name and heading
  anchor: `Tab.help` and `SettingsPage.help` in the gateway, and `HelpButton(...)` / `openHelp(...)`
  calls in the companion. If you rename a docs page or one of those headings, update the links
  there too. New settings belong in [docs/settings.md](docs/settings.md).
- **Diagrams** are Mermaid blocks in the Markdown, which GitHub renders. The graphics in
  `docs/images/` are hand-written SVG in the apps' colours: edit them as text, and keep the `<title>`
  and `<desc>` up to date for screen readers.
- **The website** at <https://sms-gateway-android.lazyway.io> is built from `site/` (the landing
  page, styles and build script) and `docs/` (the user guide, rendered as is). The guide's page
  order comes from the table in `docs/README.md`, and a new page must be listed there or the build
  fails. Preview it with `cd site && npm install && npm run serve`, then open
  <http://localhost:4000>. Pushes to `main` that touch `docs/` or `site/` publish it.
- Add unit tests for logic that doesn't need a phone (signing, retry timing, parsing, and so on).
- Follow the Kotlin [coding conventions](https://kotlinlang.org/docs/coding-conventions.html).

## Pull requests

1. Branch from `main`.
2. Make sure `./gradlew assembleDebug testDebugUnitTest` passes. CI runs the same on every pull request.
3. Describe what changed and how you tested it, including on which phone if it touches SMS.
4. CI attaches a debug APK to every pull request, so reviewers can install and try it.

## Releases (maintainers)

Pushing a version tag builds two signed APKs and publishes them on the
[Releases page](https://github.com/jpbaking/sms-gateway-android/releases): the gateway
(`sms-gateway-<tag>.apk`) and the companion app (`gateway-sms-companion-<tag>.apk`), with a
`SHA256SUMS.txt` for both.

| Tag | Published as |
| --- | --- |
| `v0.2.0-dev.1`, `v0.2.0-alpha.1`, `v0.2.0-beta.1` | Pre-release |
| `v1.0.0` | Full release |

```sh
git checkout main && git pull
git tag v0.1.0-beta.1
git push origin v0.1.0-beta.1
```

The version name comes from the tag. The version code is the workflow run number, which only ever
grows, so every release installs over the previous one. Both apps get the same version and are
signed with the same key. The in-app help of a release opens the docs at its own tag, so fix docs
before tagging; builds without a tag (local, CI, debug) open `main`.

### One-time signing setup

Android installs an update only if it's signed with the same key as the installed app, so every
release must use the same keystore. Create it once and **back it up somewhere safe**: if it's lost,
users have to uninstall and reinstall.

```sh
keytool -genkeypair -v -keystore release.jks -alias smsgateway \
  -keyalg RSA -keysize 4096 -validity 10000
```

Add these repository secrets, either in Settings → Secrets and variables → Actions, or with
[`gh`](https://cli.github.com/). Run this from the folder that contains `release.jks`:

```sh
REPO=jpbaking/sms-gateway-android

# macOS
base64 -i release.jks | gh secret set SIGNING_KEYSTORE_BASE64 -R $REPO
# Linux
base64 -w0 release.jks | gh secret set SIGNING_KEYSTORE_BASE64 -R $REPO

gh secret set SIGNING_KEYSTORE_PASSWORD -R $REPO   # the password you gave keytool
gh secret set SIGNING_KEY_ALIAS -R $REPO           # smsgateway
gh secret set SIGNING_KEY_PASSWORD -R $REPO        # same password: keytool's PKCS12 keystores use one password

gh secret list -R $REPO                            # should list all four
```

## License

By contributing, you agree that your contributions are licensed under the project's
[BSD 3-Clause License](LICENSE).
