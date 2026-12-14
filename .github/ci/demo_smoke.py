"""Verify HQ's built-in demo through visible app labels on the fresh CI AVD."""

import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "net.sitekings.hermeshq.debug"
DUMP = "/sdcard/hq-ci-window.xml"


def adb(*args):
    return subprocess.check_output(["adb", *map(str, args)], timeout=15)


def shell(*args):
    return adb("shell", *args).decode().strip()


def app_labels():
    # Only read a fresh dump. UIAutomator can return without a dump while the UI is busy.
    if "dumped" not in shell("uiautomator", "dump", DUMP).lower():
        return {}
    tree = ET.fromstring(adb("exec-out", "cat", DUMP))
    labels = {}
    for node in tree.iter("node"):
        if node.get("package") == PACKAGE and node.get("enabled") == "true":
            for key in ("text", "content-desc"):
                if label := node.get(key):
                    labels.setdefault(label, node)
    return labels


def wait_for(options, *, scroll=False):
    """Return the first matching (required labels, action label) and its UI nodes."""
    for attempt in range(6):
        labels = app_labels()
        for required, action in options:
            if all(label in labels for label in required):
                return action, labels
        if scroll and attempt == 1:
            # The demo button can be below the fold on the sign-in form.
            shell("input", "swipe", 360, 1030, 360, 320, 400)
        time.sleep(1)
    raise RuntimeError(f"Expected HQ UI labels: {[required for required, _ in options]}")


def tap(label, labels):
    left, top, right, bottom = map(int, re.findall(r"-?\d+", labels[label].attrib["bounds"]))
    if left >= right or top >= bottom:
        raise RuntimeError(f"No visible bounds for {label!r}")
    print(f"Tap {label}", flush=True)
    shell("input", "tap", (left + right) // 2, (top + bottom) // 2)


def require_app_focus():
    if not any(
        re.search(rf"\b{re.escape(PACKAGE)}/", line)
        for line in shell("dumpsys", "window", "displays").splitlines()
        if "mCurrentFocus=" in line
    ):
        raise RuntimeError("HQ is not in the foreground; refusing to save a screenshot")


def smoke(output):
    demo = "Try the Demo"
    address = "I Already Have an Address"
    action, labels = wait_for([((demo,), demo), ((address,), address)])
    tap(action, labels)
    if action == address:
        action, labels = wait_for([((demo,), demo)], scroll=True)
        tap(action, labels)

    # The arriving bot can open chat from Say Hello; otherwise use Atlas in the Bots roster.
    chat = (("Atlas", "Add"), None)
    options = [chat, (("Say Hello",), "Say Hello"), (("Bots", "Atlas"), "Atlas")]
    while True:
        action, labels = wait_for(options)
        if action is None:
            break
        tap(action, labels)
        options = [option for option in options if option[1] != action]

    require_app_focus()
    image = adb("exec-out", "screencap", "-p")
    require_app_focus()
    if (len(image) < 24 or image[:8] != b"\x89PNG\r\n\x1a\n"
            or struct.unpack(">II", image[16:24]) != (720, 1280)):
        raise RuntimeError("Expected a 720x1280 PNG from the emulator")
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(image)
    print("Verified the offline Atlas demo chat (Atlas title and Add control).")


if __name__ == "__main__":
    smoke(Path(sys.argv[1]))
