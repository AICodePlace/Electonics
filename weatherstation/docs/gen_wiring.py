#!/usr/bin/env python3
"""Generates the wiring diagrams (SVG) in this folder:  python docs/gen_wiring.py"""
from pathlib import Path

HERE = Path(__file__).parent
W, H = 1130, 640
OX = 130  # board+sensors drawing is shifted right to make room for the power supply
LEFT = ["A0", "RSV", "RSV", "SD3", "SD2", "SD1", "CMD", "SD0", "CLK", "GND", "3V3", "EN", "RST", "GND", "VIN"]
C5V = "#8e44ad"
COL = {"5V": "#8e44ad", "3V3": "#d62728", "GND": "#222222", "SDA": "#e69500", "SCL": "#1a9a3a", "DATA": "#1f6fd1"}
# right-hand header of a NodeMCU v2/v3 (antenna at the top, USB at the bottom)
HEADER = ["D0", "D1", "D2", "D3", "D4", "3V3", "GND", "D5", "D6", "D7", "D8", "RX", "TX", "GND", "3V3"]
GPIO = {"D0": 16, "D1": 5, "D2": 4, "D3": 0, "D4": 2, "D5": 14, "D6": 12, "D7": 13, "D8": 15, "RX": 3, "TX": 1}
PIN_Y0, PIN_DY = 110, 26
BUS_X = {"3V3": 400, "GND": 430, "SDA": 460, "SCL": 490}
DHT_X = 520
MOD_X = 620


def pin_y(name, nth=0):
    return PIN_Y0 + PIN_DY * [i for i, p in enumerate(HEADER) if p == name][nth]


def esc(s):
    return s.replace("&", "&amp;").replace("<", "&lt;")


def diagram(title, subtitle, sda, scl, dht, board_note, oled=False):
    o = []
    a = o.append
    a(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" font-family="Segoe UI, Roboto, Helvetica, Arial, sans-serif">')
    a(f'<rect width="{W}" height="{H}" fill="#ffffff"/>')
    a(f'<text x="30" y="34" font-size="20" font-weight="600" fill="#191919">{esc(title)}</text>')
    a(f'<text x="30" y="56" font-size="13" fill="#555">{esc(subtitle)}</text>')

    a(f'<g transform="translate({OX} 0)">')
    # board
    a('<rect x="60" y="80" width="240" height="420" rx="14" fill="#1d2a3a"/>')
    a('<rect x="110" y="92" width="120" height="70" rx="4" fill="#c9ced6"/>')
    a('<text x="170" y="132" font-size="12" text-anchor="middle" fill="#1d2a3a">ESP-12E</text>')
    if oled:
        a('<rect x="110" y="200" width="150" height="80" rx="4" fill="#0b0f16" stroke="#4aa3ff"/>')
        a('<text x="185" y="236" font-size="12" text-anchor="middle" fill="#4aa3ff">0.96" OLED</text>')
        a('<text x="185" y="254" font-size="10" text-anchor="middle" fill="#4aa3ff">(on D6/D5 internally)</text>')
    a('<rect x="140" y="470" width="60" height="30" rx="4" fill="#9aa3ad"/>')
    a('<text x="170" y="490" font-size="11" text-anchor="middle" fill="#1d2a3a">USB</text>')
    a(f'<text x="205" y="430" font-size="12.5" text-anchor="middle" fill="#fff">{esc(board_note)}</text>')
    used = {sda: "SDA", scl: "SCL", dht: "DATA"}
    for i, p in enumerate(HEADER):
        y = PIN_Y0 + PIN_DY * i
        kind = used.get(p) or ("3V3" if p == "3V3" and i == 5 else "GND" if p == "GND" and i == 6 else None)
        a(f'<circle cx="300" cy="{y}" r="5" fill="{COL[kind] if kind else "#8a94a0"}" stroke="#fff" stroke-width="1.5"/>')
        label = p + (f" (GPIO{GPIO[p]})" if p in GPIO and p in used else "")
        a(f'<text x="290" y="{y + 4}" font-size="11" text-anchor="end" fill="{"#fff" if kind else "#9aa3ad"}" font-weight="{600 if kind else 400}">{label}</text>')

    def wire(pts, color, dash=False, width=3):
        d = "M" + " L".join(f"{x},{y}" for x, y in pts)
        extra = ' stroke-dasharray="6 5"' if dash else ""
        a(f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{width}" stroke-linejoin="round" stroke-linecap="round"{extra}/>')

    def dot(x, y, color):
        a(f'<circle cx="{x}" cy="{y}" r="5" fill="{color}" stroke="#fff" stroke-width="1.5"/>')

    # modules
    def module(y, h, name, sub, pins, color):
        a(f'<rect x="{MOD_X}" y="{y}" width="250" height="{h}" rx="10" fill="{color}"/>')
        a(f'<text x="{MOD_X + 150}" y="{y + 24}" font-size="15" font-weight="600" fill="#fff" text-anchor="middle">{esc(name)}</text>')
        a(f'<text x="{MOD_X + 150}" y="{y + 42}" font-size="11" fill="#dde6f5" text-anchor="middle">{esc(sub)}</text>')
        ys = {}
        for i, (pn, _) in enumerate(pins):
            py = y + 26 + 26 * i
            ys[pn] = py
            a(f'<text x="{MOD_X + 10}" y="{py + 4}" font-size="11" fill="#fff" font-weight="600">{esc(pn)}</text>')
        return ys

    bmp = module(90, 130, "BMP180 (GY-68)", "pressure + temperature, I2C 0x77",
                 [("VIN", "3V3"), ("GND", "GND"), ("SCL", "SCL"), ("SDA", "SDA")], "#2453a6")
    bh = module(250, 156, "BH1750 (GY-30)", "light, I2C 0x23 (ADDR low)",
                [("VCC", "3V3"), ("GND", "GND"), ("SCL", "SCL"), ("SDA", "SDA"), ("ADDR", None)], "#2a62c2")
    dht_m = module(440, 104, "DHT11 module", "temperature + humidity",
                   [("DATA/OUT", "DATA"), ("VCC (+)", "3V3"), ("GND (-)", "GND")], "#1b7fbf")

    # buses
    conns = {
        "3V3": [bmp["VIN"], bh["VCC"], dht_m["VCC (+)"]],
        "GND": [bmp["GND"], bh["GND"], dht_m["GND (-)"]],
        "SDA": [bmp["SDA"], bh["SDA"]],
        "SCL": [bmp["SCL"], bh["SCL"]],
    }
    src = {"3V3": pin_y("3V3"), "GND": pin_y("GND"), "SDA": pin_y(sda), "SCL": pin_y(scl)}
    for net in ("3V3", "GND", "SDA", "SCL"):
        x, c = BUS_X[net], COL[net]
        ys = conns[net] + [src[net]]
        wire([(x, min(ys)), (x, max(ys))], c)
        wire([(305, src[net]), (x, src[net])], c)
        dot(x, src[net], c)
        for y in conns[net]:
            wire([(x, y), (MOD_X, y)], c)
            dot(x, y, c)
    # DHT data
    dy = dht_m["DATA/OUT"]
    wire([(305, pin_y(dht)), (DHT_X, pin_y(dht)), (DHT_X, dy), (MOD_X, dy)], COL["DATA"])
    # ADDR optional
    wire([(MOD_X, bh["ADDR"]), (BUS_X["GND"], bh["ADDR"])], "#888", dash=True, width=2)
    dot(BUS_X["GND"], bh["ADDR"], COL["GND"])
    a(f'<text x="{MOD_X - 8}" y="{bh["ADDR"] - 6}" font-size="10" fill="#666" text-anchor="end">optional</text>')

    # left header (power pins)
    for i, p in enumerate(LEFT):
        y = PIN_Y0 + PIN_DY * i
        kind = "5V" if p == "VIN" else ("G5" if p == "GND" and i == 13 else None)
        fill = C5V if kind == "5V" else ("#222222" if kind else "#8a94a0")
        a(f'<circle cx="60" cy="{y}" r="5" fill="{fill}" stroke="#fff" stroke-width="1.5"/>')
        a(f'<text x="72" y="{y + 4}" font-size="11" fill="{"#fff" if kind else "#9aa3ad"}" font-weight="{600 if kind else 400}">{p}</text>')
    a("</g>")

    # 5 V supply (alternative to USB)
    yv, yg = PIN_Y0 + PIN_DY * 14, PIN_Y0 + PIN_DY * 13
    a('<rect x="14" y="366" width="118" height="146" rx="10" fill="#f3eefa" stroke="#8e44ad" stroke-width="1.5"/>')
    a('<text x="73" y="388" font-size="12" font-weight="600" text-anchor="middle" fill="#4a235a">5 V supply</text>')
    a('<text x="73" y="405" font-size="10" text-anchor="middle" fill="#6c3483">USB charger, cut USB</text>')
    a('<text x="73" y="418" font-size="10" text-anchor="middle" fill="#6c3483">cable or breakout</text>')
    a(f'<text x="124" y="{yg + 4}" font-size="11" text-anchor="end" fill="#222" font-weight="600">GND (-)</text>')
    a(f'<text x="124" y="{yv + 4}" font-size="11" text-anchor="end" fill="{C5V}" font-weight="600">+5 V (red)</text>')
    for y, c in ((yg, "#222222"), (yv, C5V)):
        wire([(132, y), (OX + 55, y)], c)
        dot(OX + 60, y, c)
    a(f'<text x="14" y="532" font-size="10.5" fill="#555">Optional: instead of the USB port.</text>')
    a(f'<text x="14" y="546" font-size="10.5" fill="#555">Never 5 V on a 3V3 pin!</text>')

    # legend
    ly = 590
    items = [("5V", "5 V in (VIN)"), ("3V3", "3.3 V"), ("GND", "GND"), ("SDA", f"I2C SDA ({sda})"), ("SCL", f"I2C SCL ({scl})"), ("DATA", f"DHT data ({dht})")]
    x = 30
    for k, lab in items:
        a(f'<line x1="{x}" y1="{ly}" x2="{x + 26}" y2="{ly}" stroke="{COL[k]}" stroke-width="4" stroke-linecap="round"/>')
        a(f'<text x="{x + 34}" y="{ly + 4}" font-size="12" fill="#333">{esc(lab)}</text>')
        x += 40 + 8 * len(lab) + 24
    a(f'<text x="30" y="{ly + 28}" font-size="11" fill="#666">Board power: USB port, or 5 V on VIN + GND (bottom-left pins, next to USB). Sensors always on 3V3: the ESP8266 pins are 3.3 V only. Dots = connection; crossing lines without a dot are not connected.</text>')
    a("</svg>")
    return "\n".join(o)


if __name__ == "__main__":
    (HERE / "wiring-nodemcu.svg").write_text(
        diagram("Wiring - plain NodeMCU ESP8266 (no display)", "firmware env: nodemcu   |   I2C bus shared by BMP180 + BH1750",
                "D2", "D1", "D7", "NodeMCU v2/v3")
    )
    (HERE / "wiring-oled-board.svg").write_text(
        diagram("Wiring - ideaspark ESP8266 board with 0.96\" OLED", "firmware env: nodemcu_oled   |   sensors share the OLED's I2C bus (D6/D5)   |   follow the pin labels printed on your board",
                "D6", "D5", "D7", "ideaspark ESP8266 OLED", oled=True)
    )
    print("written")
