# Optional plugins

Plugins here are **not part of the app**: the root build doesn't build them and `bscode-dist` doesn't
ship them. Build them, then load the jars while bscode runs.

```sh
mvn -f plugins/pom.xml install      # the root build must have been installed once (mvn install)
```

To load a plugin, use **Plugins → Install / update** for each jar, or copy the jars into the app's
`plugins/` folder (`~/.bscode/app/plugins` for an installed package). Replace a jar to update the plugin,
and remove it to unload it. Load the `-i18n` jar with its plugin for the Turkish, German, French and
Spanish texts; English works without it.

## bscode-requests: the Requests page

`bscode-requests/target/bscode-requests-<version>.jar` and
`bscode-requests-i18n/target/bscode-requests-i18n-<version>.jar`.

Adds a **Requests** page (the paper-plane icon) that sends a request to an address. You pick a protocol,
and can optionally give headers and a body.

| Protocol | Address | What happens |
|---|---|---|
| HTTP, HTTPS | `https://host/path` | One request with any method (GET, POST, PUT, PATCH, DELETE, HEAD, OPTIONS or one you type); the answer's status, time, size, headers and body (JSON formatted, binary shown in hex, Save body…) |
| WebSocket, WebSocket (TLS) | `ws://`, `wss://` | Opens the connection with your headers (`Sec-WebSocket-Protocol` asks for subprotocols); text messages both ways, binary ones shown in hex |
| Server-Sent Events | `https://` or `http://` | A request (GET, or POST with the body) whose events are listed as they arrive |
| TCP, TLS | `tcp://host:port`, `tls://host:port` | A connection; what you type is sent as UTF-8, what comes back is listed. TLS checks the certificate and the host name |
| UDP | `udp://host:port` | Each message is one datagram; answers are listed |

- Typing an address with a scheme picks the protocol. Without a scheme, the protocol's own is used.
- For a session (everything but HTTP and HTTPS), the body is sent as the first message once connected.
  You can then send more messages, until **Disconnect**.
- Options: the HTTP version, a time limit, following redirects, and the line ending for TCP, TLS and UDP
  (none, LF or CRLF after each message).
- Everything goes through **Settings → Network**: the proxy, the trusted certificates and the connect
  time limit. TCP, TLS and UDP connect directly, or through a SOCKS proxy when the network settings choose one.
- History lists the requests sent while the app runs (up to 50); click one to fill in the form again.
  It is not saved.
- Headers the connection sets itself (`Host`, `Content-Length`, `Connection`, `Upgrade`, `Expect`, the
  WebSocket handshake's) are refused with a message. Bodies over 16 MB are cut (the size is still shown).
