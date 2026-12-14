# Public access with Cloudflare Tunnel

The app has [cloudflared](https://github.com/cloudflare/cloudflared) built in. When the tunnel is on,
the phone connects out to Cloudflare, and the API becomes reachable at a public HTTPS URL. You don't
need to open ports, set up port forwarding, or have a public IP, so it also works on mobile data.

> Anyone who knows the URL can reach the API. Requests still need an API key, so keep your keys
> secret, and revoke any key you think has leaked. See [Security](security.md).

```mermaid
sequenceDiagram
    participant C as Your app
    participant CF as Cloudflare
    participant T as cloudflared<br/>(on the phone)
    participant G as Gateway API<br/>(localhost:8080)
    T->>CF: Connects out when the server starts
    Note over CF,T: No open ports or public IP needed
    C->>CF: HTTPS request to sms.example.com
    CF->>T: Passed down the tunnel
    T->>G: http://localhost:8080
    G-->>C: The response goes back the same way
```

Cloudflare handles HTTPS for the public address. On the phone, cloudflared passes requests to the
gateway's plain HTTP port on the phone itself, which is why the tunnel works in every
[Who can connect](security.md#who-can-connect) mode and whether or not [HTTPS](https.md) is on.

## What you need

A free Cloudflare account and a domain on Cloudflare. The tunnel gets your own hostname, such as
`https://sms.example.com`, which never changes.

> **Quick tunnels are gone.** Earlier versions could also start a tunnel with no account, at a
> random `trycloudflare.com` URL. That made it too easy to put the gateway on the internet without
> meaning to, so the option has been removed. If you were using one, the app turned the tunnel off
> when it updated and says so on the **Status** tab. Set up your own tunnel below to get public
> access back.

## Set up your own tunnel

1. In the [Cloudflare dashboard](https://one.dash.cloudflare.com/), open **Zero Trust > Networks > Tunnels**
   and create a tunnel of type **Cloudflared**.
2. On the install step, copy the token. It's the long string after `--token` in any of the install
   commands. You don't need to install anything.
3. Add a **public hostname**, for example `sms.example.com`, with service type **HTTP** and URL
   `localhost:8080` (use the port shown in the app).
4. In the app, open **Settings → Public access** and tap **Edit**. Turn on **Enable tunnel**, paste
   the token, optionally type the hostname so the app can show it, and tap **Save**. The app asks
   you to confirm before it makes the API public.
5. The tunnel starts whenever the server is running, and shows **Connected** once it's up. The
   public URL is also listed on the **Status** tab.

```sh
curl https://sms.example.com/api/v1/sims -H "X-API-Key: sgw_your_key"
```

The token is stored encrypted on the phone, like the other secrets. To use a different tunnel,
paste a new token. **Remove token** deletes it.

## Tunnel only

If the tunnel is the only way you reach the gateway, set **Settings → Server → Who can connect** to
**Tunnel only**. The server then listens on the phone itself and nothing else, so no device on
Wi-Fi or mobile data can connect to it directly. See [Who can connect](security.md#who-can-connect).

**Tunnel only** can only be picked while the tunnel is turned on and has a token, because without
the tunnel nothing could reach the gateway at all. For the same reason, turning the tunnel off or
removing its token while in **Tunnel only** asks first, then switches **Who can connect** to
**Local network** and restarts the server. Devices on the same network can then connect again
(they still need an API key), so cancel if that isn't what you want.

Give the key you use over the tunnel only the [scopes](api.md#scopes) it needs. A public URL is
the place where a leaked key costs the most.

## Protect with Cloudflare Access

By default, anyone who knows your tunnel's URL can reach the phone (where the gateway rejects
requests without a valid API key). To stop unauthenticated traffic at Cloudflare's edge before it
ever reaches the phone, put the tunnel hostname behind a **Cloudflare Access** application with a
service token:

1. In the [Cloudflare dashboard](https://one.dash.cloudflare.com/), open **Zero Trust > Access >
   Service Auth > Service Tokens** and create a service token. Save the **Client ID** and **Client
   secret** (the secret is shown once) and note the expiry date (one year by default) so you can
   rotate it before it expires. Service tokens do not use Zero Trust seats.
2. Open **Zero Trust > Access > Applications** and add a **Self-hosted** application for your
   tunnel hostname (for example `sms.example.com`).
3. Add a policy with action **Service Auth** (not *Allow*, which expects a person to sign in) that
   includes the service token you created.
4. Send both `CF-Access-Client-Id` and `CF-Access-Client-Secret` on every request alongside your
   API key:

```sh
curl https://sms.example.com/api/v1/sims \
  -H "CF-Access-Client-Id: <id>.access" \
  -H "CF-Access-Client-Secret: <secret>" \
  -H "X-API-Key: sgw_…"
```

The gateway app itself needs no change — only clients do. In the [companion app](companion.md),
expand **Cloudflare Access** under **Settings** and enter the **Client ID** and **Client secret**.

## Reconnecting

The tunnel is meant to stay up unattended:

- **When the network comes back or changes**, for example Wi-Fi returning or the phone switching
  between Wi-Fi and mobile data, the app restarts cloudflared right away instead of waiting for
  cloudflared's own retry timer. This usually takes a few seconds.
- **If cloudflared stops or crashes**, the app starts it again after 2s, then 4s, 8s, and so on,
  up to one minute between tries.
- **With no network at all**, it waits and reconnects as soon as Wi-Fi or mobile data is back.

When the screen has been off for a while, Android's battery saving can cut the app off from the
network. Tap **Allow running in background** on the **Status** tab, and see
[Troubleshooting](troubleshooting.md) for phone brands with extra battery savers.

## Good to know

- **Phones:** cloudflared is included for ARM phones (`arm64-v8a` and `armeabi-v7a`), which covers
  nearly every Android phone. On other processors the section says it isn't available.
- **APK size:** cloudflared adds about 20 MB to the APK download, and about 30 MB once installed.
- **Battery and data:** the tunnel keeps a few connections to Cloudflare open, which uses a little
  more battery and some background data.
- **Log:** tap **Show** on the **Log** card under **Settings → Public access** to see what cloudflared is doing. It's useful
  when a token is rejected or the tunnel won't connect.
