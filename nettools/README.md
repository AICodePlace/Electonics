# Net Tools: network toolkit for Android

## Install
Download **[NetTools.apk](https://github.com/AICodePlace/electonics/releases/download/nettools-latest/NetTools.apk)** on your phone and open it. Each push to `nettools/` builds a new APK at the same link.

## Devices
- Scans your Wi-Fi or Ethernet network and lists every device that answers. For each one it shows the **name** (NetBIOS / Windows / Samba name, or DNS), its **response time**, and its **open ports with service names** (web, SSH, SMB, printer, camera, Home Assistant, Plex, …). Your phone and your router are marked.
- Tap a device to: **open its web page** (if it has one), **ping**, **scan all ports**, **traceroute**, **copy its IP**, or **save it for Wake-on-LAN**.
- How it works without root: it tries TCP connections to common ports, 48 addresses at a time. An open port, or a "connection refused", means something is there.
- Android 10 and later hide MAC addresses from apps, so device makers can't be shown.

## Tools
| Tool | What it does |
|---|---|
| **Ping** | 10 pings, showing min/avg/max, packet loss and a latency chart. It uses the system ping, and falls back to a TCP connect-time ping if that isn't available. |
| **Traceroute** | Shows every router on the way to a host, with names and times. It works without root by pinging with increasing TTL. |
| **Port scan** | Scans common ports (about 70 well-known services), 1–1024, or a custom list like `22,80,8000-8100`, 100 ports at a time. |
| **DNS** | Shows all addresses for a name, the reverse name, and how long the lookup took. |
| **Wake-on-LAN** | Saves PCs and NAS boxes by MAC address, and turns them on with one tap. It sends a magic packet to the subnet broadcast and to 255.255.255.255, on ports 9 and 7. |
| **Speed test** | Measures internet ping, download and upload using Cloudflare's public speed test, with 4 parallel streams for 8 s each. Live numbers appear while it runs. |

## Wi-Fi
- Shows the current connection: network name, signal (dBm and in words), band and channel, link speed, IP/prefix, router, DNS servers and access point.
- Lists nearby networks with signal, band, channel and security, and a **2.4 GHz channel crowding chart** that tells you which of channels 1, 6 and 11 is least busy.
- Android only shows Wi-Fi names to apps with location permission. The app asks for it on this tab and doesn't store or send anything.

## Tests
`core` is plain Kotlin and is tested on a normal computer:
- subnet maths;
- open, closed and silent ports;
- the device scan;
- the port scan;
- Wake-on-LAN packet format;
- ping and traceroute output parsing;
- DNS;
- the speed test against a local server;
- the NetBIOS name query against a real Samba name service.
```
cd nettools && ./gradlew :core:test
```
