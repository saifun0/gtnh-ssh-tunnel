# SSH Tunnel

A server-side Forge mod for **Minecraft 1.7.10** (built for **GT: New Horizons**, works with any 1.7.10 Forge server) that makes your server reachable from the internet through a **reverse SSH tunnel** to a VPS.

Start the server and it connects to the VPS on its own, stays connected and reconnects if the connection drops. You don't need to open router ports or run a separate tunnel script, and **clients don't need the mod**.

```
 Player ──► VPS:25565 ══════ SSH tunnel (ssh -R) ══════► your machine ──► Minecraft server :25565
            (public IP)        opened by this mod         (behind NAT / CGNAT)
```

## Features

- Opens the tunnel automatically once the server has started, and closes it when the server stops.
- Reconnects with exponential backoff (5 s → 10 s → … → 60 s by default) and uses keep-alives to detect dead connections.
- **Two SSH backends**
  - `builtin`: a pure-Java SSH client ([JSch](https://github.com/mwiede/jsch), shaded and relocated so it can't clash with other mods). It supports keys (OpenSSH / PEM / PuTTY, including encrypted ones) and passwords.
  - `system`: the OpenSSH `ssh` executable that ships with Windows 10+, Linux and macOS.
  - `auto` (default): uses `builtin`, and switches to `system` when the JVM can't handle the key type (ed25519 on Java 8).
- Host key verification: OpenSSH-style `accept-new` / `yes` / `no`, plus optional **fingerprint pinning**.
- Secrets can live in the config file **or** in environment variables.
- Extra forwards (RCON, a TCP voice-chat port, a web map, …).
- Detects the server port and `server-ip` from `server.properties` automatically.
- `/sshtunnel status|restart|reload|stop|start` for ops and the server console.

## Installation

1. Download `sshtunnel-<version>.jar` from [Releases](../../releases) and put it into the server's `mods/` folder.
2. Start the server once. This generates `config/sshtunnel.cfg`.
3. Fill in at least `ssh.host`, `ssh.user` and a credential (see below), then either restart the server or run `/sshtunnel reload`.

The log then shows something like:

```
[SSH Tunnel] Starting SSH tunnel to mctunnel@203.0.113.10:22
[SSH Tunnel] Trusting new host key for 203.0.113.10: SHA256:q1w2e3r4t5y6u7i8o9p0...
[SSH Tunnel] Tunnel up (builtin): VPS 0.0.0.0:25565 -> 127.0.0.1:25565
[SSH Tunnel] Players can now join via 203.0.113.10
```

### Minimal config

```cfg
ssh {
    S:host=203.0.113.10
    S:user=mctunnel
}

auth {
    # relative to the server folder, or ~/.ssh/... for the user's home
    S:privateKeyPath=config/sshtunnel/id_ed25519
}
```

### Secrets via environment variables

Environment variables take precedence over the config file, so you can keep secrets out of it entirely:

| Variable | Overrides |
|---|---|
| `SSHTUNNEL_HOST` | `ssh.host` |
| `SSHTUNNEL_PORT` | `ssh.port` |
| `SSHTUNNEL_USER` | `ssh.user` |
| `SSHTUNNEL_PASSWORD` | `auth.password` |
| `SSHTUNNEL_PRIVATE_KEY` | `auth.privateKeyPath` |
| `SSHTUNNEL_PRIVATE_KEY_PASSPHRASE` | `auth.privateKeyPassphrase` |

```bat
:: Windows start script
set SSHTUNNEL_PASSWORD=hunter2
java -Xmx12G -jar forge-1.7.10-...-universal.jar nogui
```

```sh
# Linux
SSHTUNNEL_PRIVATE_KEY_PASSPHRASE='...' ./startserver.sh
```

> `config/sshtunnel.cfg` holds credentials, so don't commit it or share it publicly. Key authentication is strongly recommended over passwords.

## Configuration reference

| Key | Default | Description |
|---|---|---|
| `general.enabled` | `true` | Master switch. |
| `general.backend` | `auto` | `auto`, `builtin` or `system` (see above). |
| `general.publicAddress` | *(empty)* | Address players use, e.g. `play.example.com`. Only used in logs and status output. |
| `general.verboseLogging` | `false` | Log SSH protocol details, for troubleshooting. |
| `ssh.host` | *(empty)* | VPS hostname or IP. **Required.** |
| `ssh.port` | `22` | VPS SSH port. |
| `ssh.user` | *(empty)* | SSH user. **Required.** |
| `ssh.strictHostKeyChecking` | `accept-new` | `accept-new`: trust on first use and refuse if the key changes later. `yes`: the key must already be in `knownHostsFile`. `no`: insecure. |
| `ssh.hostKeyFingerprint` | *(empty)* | Pin the host key, e.g. `SHA256:q1w2e3r4…`. Get it on the VPS with `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`. Builtin backend only. |
| `ssh.knownHostsFile` | `config/sshtunnel/known_hosts` | Trusted host keys, in OpenSSH format. Both backends share this file. |
| `auth.privateKeyPath` | *(empty)* | Private key file. If neither a key nor a password is set, `~/.ssh/id_ed25519`, `id_ecdsa` and `id_rsa` are tried. |
| `auth.privateKeyPassphrase` | *(empty)* | Passphrase for an encrypted key (builtin backend). |
| `auth.password` | *(empty)* | SSH password (builtin backend). |
| `tunnel.remoteBindAddress` | `0.0.0.0` | Address the VPS listens on. |
| `tunnel.remotePort` | `-1` | Public port on the VPS. `-1` means the same as the server port. |
| `tunnel.localHost` | *(empty)* | Where the tunnel delivers traffic locally. Empty means the `server-ip` setting, or `127.0.0.1` if that is blank. |
| `tunnel.localPort` | `-1` | Local server port. `-1` means it is detected automatically. |
| `tunnel.extraForwards` | *(none)* | Extra forwards, one per line: `[bind:]remotePort:localHost:localPort`. |
| `connection.connectTimeoutSeconds` | `15` | Connect timeout. |
| `connection.keepAliveIntervalSeconds` | `15` | Same as `ServerAliveInterval`. |
| `connection.keepAliveMaxCount` | `3` | Same as `ServerAliveCountMax`. |
| `connection.reconnectDelaySeconds` | `5` | First reconnect delay. It doubles after each failed attempt. |
| `connection.maxReconnectDelaySeconds` | `60` | Maximum reconnect delay. |
| `advanced.sshExecutable` | `ssh` | Path to the OpenSSH client (system backend). |
| `advanced.extraSshOptions` | *(none)* | Extra arguments for the OpenSSH client. |

## Java and key compatibility

| Java | ed25519 key | RSA / ECDSA key | Password |
|---|---|---|---|
| 17, 21, 25 (modern GTNH with lwjgl3ify) | builtin ✅ | builtin ✅ | builtin ✅ |
| 8 | `auto` falls back to the system `ssh` ✅ | builtin ✅ | builtin ✅ |

The system backend supports only non-interactive key authentication. It can't use passwords or passphrases; use an unencrypted key or `ssh-agent` instead.

## VPS setup

These steps are for a typical Linux VPS (Debian/Ubuntu); run them as root.

1. **Create a locked-down user** that can only forward ports:

   ```sh
   adduser --disabled-password --gecos "" mctunnel
   mkdir -p /home/mctunnel/.ssh
   ```

2. **Generate a key** on the Minecraft machine (`ssh-keygen -t ed25519 -f mc_tunnel -N ""`). Then add the public key to `/home/mctunnel/.ssh/authorized_keys` on the VPS. You can restrict it to forwarding only:

   ```
   restrict,port-forwarding,permitlisten="0.0.0.0:25565" ssh-ed25519 AAAA... minecraft-server
   ```

   ```sh
   chown -R mctunnel:mctunnel /home/mctunnel/.ssh && chmod 700 /home/mctunnel/.ssh && chmod 600 /home/mctunnel/.ssh/authorized_keys
   ```

3. **Allow public binding** of forwarded ports. Without this, the port only listens on the VPS's localhost. Add this to `/etc/ssh/sshd_config`:

   ```
   Match User mctunnel
       GatewayPorts clientspecified
       AllowTcpForwarding remote
       X11Forwarding no
       PermitTTY no
   ```

   Then run `systemctl restart ssh`.

4. **Open the port** in the VPS firewall, for example `ufw allow 25565/tcp`.

5. Point your domain's DNS `A` record at the VPS IP if you want players to join by name.

## Commands

`/sshtunnel [status|restart|reload|stop|start]` requires op permission level 3; the server console can always use it.

- `status`: current state, backend, forwards, uptime and the last error
- `restart` / `reload`: reload `sshtunnel.cfg` and reconnect
- `stop` / `start`: take the tunnel down or bring it back up

## Troubleshooting

| Message | Fix |
|---|---|
| `SSH tunnel is not configured: ssh.host is not set` | Fill in `config/sshtunnel.cfg`, then run `/sshtunnel reload`. |
| `Auth fail` | Check the user, the key path and that the **public** key is in `authorized_keys` on the VPS. |
| `VPS refused forward …` | The port is already in use on the VPS (often an old session still holding it, which clears up within a minute), or `permitlisten` / `AllowTcpForwarding` forbids it. |
| Tunnel is up, but players time out | Open the port in the VPS firewall and set `GatewayPorts clientspecified`. |
| `HostKey has been changed` | The VPS host key changed. If you reinstalled the VPS, delete its line from `config/sshtunnel/known_hosts`. |

## Known limitations

- Every player appears to connect from `127.0.0.1`, because the traffic arrives through the tunnel. IP bans and IP-based anti-cheat therefore don't work; ban by name instead.
- SSH forwards TCP only, so UDP-based services can't be tunneled.
- The tunnel runs only on dedicated servers. In single player the mod does nothing.

## Building

Requires JDK 8 and JDK 25 (Gradle toolchains). The version comes from the latest git tag.

```sh
./gradlew build
# -> build/libs/sshtunnel-<version>.jar
```

## License

MIT, see [LICENSE](LICENSE). Bundles [JSch](https://github.com/mwiede/jsch) (BSD-style license).
