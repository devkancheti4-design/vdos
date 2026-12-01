#!/usr/bin/env python3
"""test_map.py - does the 3-D map of the Mac find the right function for a plain request?

40 requests, written with their right answers (from mac.py's function names) BEFORE any of them was searched; the six requests tried
while building the page are not in the set. Each request is read three ways (words = Live Vector Space alone, meaning = MiniLM,
both = the two fused) and scored by where the first right answer lands: top-1 and top-5. Nothing on the Mac is run.

    /opt/homebrew/bin/python3 test_map.py
"""
import json
import time
from pathlib import Path

import mapsearch

HERE = Path(__file__).resolve().parent
TESTS = [
    # system basics
    ("how much battery do I have", ["battery_status"]),
    ("turn the volume down to 20", ["volume_set"]),
    ("mute my mac", ["mute"]),
    ("unmute the sound", ["unmute"]),
    ("how much free disk space is left", ["disk_space"]),
    ("what's my ip address", ["ip_address"]),
    ("which wifi am I connected to", ["wifi_network"]),
    ("how long has my mac been on", ["uptime"]),
    ("what version of macos is this", ["macos_version"]),
    ("what time is it", ["time_now"]),
    ("lock my screen", ["lock_screen"]),
    ("take a screenshot", ["screenshot"]),
    ("search google for cheap flights to delhi", ["search_the_web", "safari_search_the_web"]),
    ("say hello out loud", ["say_aloud", "tool_say"]),
    ("switch to light mode", ["dark_mode_set"]),
    ("is the processor busy", ["cpu_load"]),
    ("how much memory is being used", ["memory_use"]),
    # folders
    ("open my documents folder", ["open_documents"]),
    ("show me the desktop folder", ["open_desktop"]),
    ("find files about invoices", ["find_files"]),
    ("open icloud drive", ["open_icloud_drive"]),
    # settings pages
    ("open bluetooth settings", ["settings_bluetooth"]),
    ("change my display settings", ["settings_displays"]),
    ("sound settings", ["settings_sound"]),
    ("keyboard settings", ["settings_keyboard"]),
    ("turn off notifications for apps", ["settings_notifications"]),
    # apps
    ("open spotify", ["spotify_open"]),
    ("quit chrome", ["google_chrome_quit", "google_chrome_quit_2"]),
    ("launch safari", ["safari_open"]),
    ("open the calculator", ["calculator_open"]),
    # app commands and settings
    ("pause the music", ["music_pause", "music_playpause", "spotify_pause", "spotify_playpause"]),
    ("go back to the previous song", ["music_previous_track", "music_back_track", "spotify_previous_track"]),
    ("skip this song on spotify", ["spotify_next_track"]),
    ("what song is playing right now", ["spotify_get_current_track", "music_get_current_track"]),
    ("set spotify volume to 50", ["spotify_set_sound_volume"]),
    ("turn shuffle on in music", ["music_set_shuffle_enabled"]),
    ("add this page to my reading list", ["safari_add_reading_list_item"]),
    # tools
    ("compress a folder into a zip file", ["tool_zip", "tool_ditto"]),
    ("list the running processes", ["tool_ps", "tool_top"]),
    ("resize an image", ["tool_sips"]),
]


def main():
    t0 = time.time()
    mapsearch.load()
    report = {"made": time.strftime("%Y-%m-%d %H:%M"), "n": len(TESTS), "modes": {}, "rows": []}
    for mode in ("words", "meaning", "both"):
        top1 = top5 = 0
        for q, right in TESTS:
            res = [r["name"] for r in mapsearch.search(q, mode, 50)]
            rank = next((i for i, n in enumerate(res) if n in right), None)
            top1 += rank == 0
            top5 += rank is not None and rank < 5
            report["rows"].append({"mode": mode, "q": q, "right": right, "rank": None if rank is None else rank + 1, "got": res[:3]})
        report["modes"][mode] = {"top1": top1, "top5": top5}
        print(f"{mode:8} top-1 {top1}/{len(TESTS)}   top-5 {top5}/{len(TESTS)}")
    for r in report["rows"]:
        if r["mode"] == "both" and (r["rank"] is None or r["rank"] > 1):
            print(f"  both: {r['q']!r}: right answer at {r['rank'] or '>50'}; top 3 {r['got']}")
    (HERE / "test-map.json").write_text(json.dumps(report, indent=1))
    print(f"({time.time() - t0:.1f} s)")


if __name__ == "__main__":
    main()
