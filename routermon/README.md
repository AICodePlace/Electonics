# Router Monitor: live stats for a MikroTik RouterBOARD

## Install
Download **[RouterMonitor.apk](https://github.com/AICodePlace/electonics/releases/download/routermon-latest/RouterMonitor.apk)** on your phone and open it. Each push to `routermon/` builds a new APK at the same link.

## Set up the router (one time)
The app talks to the router through the **RouterOS API on port 8728**. It works with RouterOS v6 and v7.

1. In WinBox or WebFig, go to **IP → Services** and make sure **api** is enabled. To be safe, set *Available From* to your LAN, for example `192.168.88.0/24`.
2. Recommended: make a **read-only user** for the app, under **System → Users → Add** with group **read**. It can see everything but change nothing.

You can also do both from the terminal:
```
/ip service enable api
/ip service set api address=192.168.88.0/24
/user add name=monitor group=read password=CHANGE-ME
```

## Set up the app
On first start the app opens **Settings**:
- **IP address:** the router's address, for example `192.168.88.1`.
- **API port:** `8728`.
- **Username** and **password**. The password is encrypted with a key in the Android Keystore and is never sent anywhere except to the router.
- Tap **Test connection**, then **Save**.

You can also choose how often it updates (1, 2, 5 or 10 s), the ping target (default `1.1.1.1`), and the internet interface. By default the internet interface is detected from the default route, including PPPoE, DHCP and LTE.

## What it shows
| Tab | Contents |
|---|---|
| **Dashboard** | Online or offline status, live **download and upload** speed, ping and packet loss (measured from the router), WAN port and its link speed, WAN IP, public IP and gateway, and data used since the router booted. **Graphs:** internet traffic, ping, CPU and memory, and temperature, over 1 min, 5 min, 15 min or 1 h. Touch or drag on a graph to read exact values. There is also a phone speed test (Cloudflare); watch the traffic graph while it runs. |
| **Interfaces** | Every port, bridge, VLAN, Wi-Fi and PPPoE interface, with its live speed, a small graph, link speed and duplex. Tap one for a full graph, totals, addresses, errors and link-down count. |
| **Devices** | Connected devices from the DHCP leases and the Wi-Fi registration table (wireless, wifi and CAPsMAN), with name, IP, MAC, Wi-Fi signal (dBm and bars), rate and connected time. |
| **Traffic** | Where your devices' connections go, in five views. **Now:** every live connection as "device → site", with service, TCP state and speed (only the ones moving data, or all). **By device:** each device as a header with its connections listed under it; tap a header to fold it. **Sites:** every destination, which of your devices use it, and how much. **Incoming:** connections opened from the internet (port forwards, VPN) and where they are forwarded. **Router:** the router's own connections. Rows keep their place while the numbers update: new ones are added at the bottom, closed ones fade out for 15 s, and **Re-sort by speed** puts the busiest on top. **Pause** freezes the list, and search filters by device, site, IP or service. Names come from the router's DNS cache (e.g. `www.netflix.com`) or a reverse lookup. The connection table is read only while this tab is open. |
| **Router** | Model, RouterOS version, firmware, CPU, serial and uptime, plus CPU, memory and storage meters, health (temperature and voltage), and the router log. |

Graph history is kept while the app is open, about 2 hours at the 2 s setting. The app stops polling when it is in the background, so it uses no battery there.

## Notes
- Your phone must be on the home network, or reach it through a VPN.
- Speeds come from the router's interface byte counters, so they include all traffic through that port, not only the phone's.
- The encrypted API-SSL port (8729) isn't supported, because RouterOS's default certificate-less mode uses ciphers that Android no longer supports. Limit the plain API to your LAN as shown above.

## Tests
`core` is plain Kotlin and is tested on a normal computer against a fake RouterOS API server. The tests cover:
- the API word encoding;
- login, including the old MD5 challenge;
- `!trap` and `!fatal` replies;
- RouterOS v6 and v7 health formats;
- durations and rates;
- WAN detection (DHCP, PPPoE, v6 gateway-status and failover);
- connections: parsing, direction (outgoing, incoming, local, router), per-device and per-site summaries, DNS cache names with CNAMEs, IPv4/IPv6 subnets, and steady row order;
- rate calculation, including counter resets;
- the history ring buffer.
```
cd routermon && ./gradlew :core:test
```
