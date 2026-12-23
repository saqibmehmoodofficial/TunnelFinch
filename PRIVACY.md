# TunnelFinch privacy

TunnelFinch has no accounts, advertising, analytics, crash reporting service or update checker. It uses Android VPN access to direct traffic from selected apps to a proxy you supply. Notification permission allows connection controls. Launcher app visibility is used locally for per-app routing. Android's document picker handles imports, backups and log exports. A document provider can sync files to its own service.

## Network contacts

- Your proxy sees your network IP and requested destinations. Your device may resolve the proxy hostname before connecting. HTTP and SOCKS5 expose credentials to the network. Use a trusted HTTPS proxy. An HTTPS proxy secures the connection to the proxy. Applications should also use end-to-end encryption.
- The default preflight and the manual Test button ask the proxy for a TCP connection to example.com on port 443. They do not request a webpage. Turn off Check before connecting to skip the preflight.
- In Proxy DNS mode, ordinary mapped names resolve at the proxy. Optional DNS over HTTPS providers see the queries sent to them through the proxy. Applications and Android Private DNS may use different resolvers.
- The optional time zone button requests https://ipapi.co/timezone/ through the chosen proxy. That service sees the exit IP. The app does not request GPS or save the answer.

## Storage and deletion

Settings and proxy logins are encrypted using an Android Keystore key. System backup is disabled. Local session logs contain times, protocols, ports, counts and errors. They omit credentials, destination addresses and packet data. Clear sessions in Logs or change retention in Settings. Exports remain outside the app. Text proxy lists and exported logs are plain text. Password-protected backups contain credentials. Delete all unneeded copies separately. Uninstalling removes local app data.

## Limits

Excluded apps, Android system exceptions, other users and privileged software are outside the tunnel's control. Unsupported traffic fails within the tunnel. If the VPN closes, Android can resume normal routing. For stricter protection select All apps and enable Always-on VPN and Block connections without VPN for this installation. Check again after migration. These settings can prevent connectivity. No proxy guarantees anonymity.
