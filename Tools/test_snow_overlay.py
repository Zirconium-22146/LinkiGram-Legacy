#!/usr/bin/env python3
"""Source-contract checks for the app-wide snow overlay (no Android SDK)."""

import re
import sys

OVERLAY = "TMessagesProj/src/main/java/app/nimarkogram/messenger/appearance/ChatWallpaperSnow.java"
CONFIG = "TMessagesProj/src/main/java/app/nimarkogram/messenger/NimarkoConfig.java"
APPEARANCE = "TMessagesProj/src/main/java/app/nimarkogram/messenger/preferences/AppearancePreferencesActivity.java"
LAUNCH = "TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java"
CHAT = "TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java"
WALLPAPER = "TMessagesProj/src/main/java/org/telegram/ui/Components/SizeNotifierFrameLayout.java"

failures = []


def read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


def check(name, condition, detail=""):
    if condition:
        print("PASS", name)
    else:
        print("FAIL", name, detail)
        failures.append(name)


overlay = read(OVERLAY)
config = read(CONFIG)
appearance = read(APPEARANCE)
launch = read(LAUNCH)
chat = read(CHAT)
wallpaper = read(WALLPAPER)

check(
    "config key exists with enabled default",
    'getBoolean("drawSnowEverywhere", true)' in config,
)
check(
    "config toggle persists the same key",
    'putBoolean("drawSnowEverywhere", drawSnowEverywhere)' in config,
)
check(
    "snow renders from the chat wallpaper before UI children",
    "wallpaperSnow.draw(view, canvas)" in chat
    and "drawWallpaperDecorations(this, canvas);" in wallpaper
    and "SnowOverlay.install()" not in launch,
)
check(
    "hidden wallpapers and disabled settings stop redraws",
    "!NimarkoConfig.drawSnowEverywhere || !view.isShown()" in overlay
    and "LiteMode.FLAG_CHAT_BACKGROUND" in overlay,
)
check(
    "AyuGram spawn is bounded",
    "MAX_FLAKES = 300" in overlay and "flakes.size() < MAX_FLAKES" in overlay,
)
check(
    "expired flakes are recycled",
    "spareFlakes.add(flake)" in overlay and "spareFlakes.remove(" in overlay,
)
check(
    "AyuGram points preserve their two widths",
    "dp(flake.thin ? 1f : 2.5f)" in overlay and "canvas.drawPoint" in overlay,
)
check(
    "redraw is throttled",
    "postInvalidateDelayed(FRAME_DELAY)" in overlay and "FRAME_DELAY = 16" in overlay,
)
check(
    "appearance screen wires the row",
    "snowEverywhereRow" in appearance
    and "NimarkoConfig.toggleDrawSnowEverywhere()" in appearance,
)
if failures:
    print("\n%d check(s) failed" % len(failures))
    sys.exit(1)
print("\nALL SNOW CHECKS PASSED")