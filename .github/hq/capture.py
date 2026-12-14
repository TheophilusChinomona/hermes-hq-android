"""Exercise HQ's offline demo on a fresh CI AVD; only export app screenshots."""
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET
import zlib
from pathlib import Path

PACKAGE = 'net.sitekings.hermeshq.debug'
GALLERY = Path('gallery')


def adb(*args):
    return subprocess.check_output(['adb', *map(str, args)], timeout=30)


def shell(*args):
    return adb('shell', *args).decode().strip()


def nodes():
    output = shell('uiautomator', 'dump', '/sdcard/window.xml')
    if 'dumped' not in output.lower():
        return []
    tree = ET.fromstring(adb('exec-out', 'cat', '/sdcard/window.xml'))
    return [n.attrib for n in tree.iter('node')]


def find(labels, package=PACKAGE, attempts=6):
    for i in range(attempts):
        ui = nodes()
        for label in labels:
            for node in ui:
                if package and node['package'] != package:
                    continue
                if label in (node['text'], node['content-desc']) and node['enabled'] == 'true':
                    return node
        if i == 1 and 'Try the Demo' in labels:
            shell('input', 'swipe', 360, 1030, 360, 320, 400)
        time.sleep(1)
    print('Demo UI:', [(n['text'] or n['content-desc'])[:50] for n in ui if n['text'] or n['content-desc']][:28])
    raise RuntimeError(f'Missing {labels}')


def tap(node):
    x, y, right, bottom = map(int, re.findall(r'-?\d+', node['bounds']))
    print('Tap', node['text'] or node['content-desc'], flush=True)
    shell('input', 'tap', (x + right) // 2, (y + bottom) // 2)
    time.sleep(2)


def shot(name):
    focus = shell('dumpsys', 'window', 'displays')
    if not any('mCurrentFocus=' in line and PACKAGE + '/' in line for line in focus.splitlines()):
        raise RuntimeError('Not an HQ screen')
    data = adb('exec-out', 'screencap', '-p')
    if not data.startswith(b'\x89PNG') or struct.unpack('>II', data[16:24]) != (720, 1280):
        raise RuntimeError('Invalid screenshot')
    (GALLERY / (name + '.png')).write_bytes(data)
    with (GALLERY / 'README.md').open('a') as out:
        out.write(f'\n## {name}\n\n![{name}]({name}.png)\n')


def demo_image():
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data))
    pixels = bytearray()
    for y in range(360):
        pixels.append(0)
        for x in range(480):
            sun = (x - 324)**2 + (y - 100)**2 < 52**2
            ridge = y > min(135 + abs(x - 145), 170 + abs(x - 355))
            pixels.extend((255, 195, 110) if sun else (64, 183, 162) if ridge else (30, 48, 86))
    header = struct.pack('>IIBBBBB', 480, 360, 8, 2, 0, 0, 0)
    Path('Horizon.png').write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header) +
                                    chunk(b'IDAT', zlib.compress(pixels)) + chunk(b'IEND', b''))
    adb('push', 'Horizon.png', '/sdcard/Download/Horizon.png')
    shell('am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d',
          'file:///sdcard/Download/Horizon.png')


def capture():
    demo_image()
    first = find(['I Already Have an Address', 'Try the Demo'])
    if 'Address' in str(first):
        tap(first)
        first = find(['Try the Demo'])
    tap(first)
    for _ in range(4):
        action = find(['Say Hello', 'Add', 'Atlas', 'Chats'])
        if 'Add' in (action['text'], action['content-desc']):
            break
        tap(action)
    add = find(['Add'])
    shot('01-chat')
    tap(add)
    find(['Camera'])
    find(['Files'])
    shot('02-add')
    tap(find(['Choose photos', 'Photos']))
    for _ in range(5):
        ui = nodes()
        image = next((n for n in ui if n['package'].endswith('.documentsui') and
                      'Horizon' in (n['text'] + n['content-desc'])), None)
        if image:
            break
        time.sleep(1)
    if not image:
        raise RuntimeError('Synthetic PNG missing from DocumentsUI')
    # DocumentsUI grid taps can focus a tile without choosing it. This fresh
    # emulator has exactly one generated photo; select it with the D-pad.
    shell('input', 'keyevent', 20, 22, 66)
    time.sleep(2)
    ui = nodes()
    if any(n['package'].endswith('.documentsui') for n in ui):
        focused = [n for n in ui if n['focused'] == 'true']
        print('Picker focus:', [n['content-desc'] for n in focused])
        shell('input', 'keyevent', 20, 66)
        time.sleep(2)
    confirm = find(['Add (1)'])
    find(['Photo 1, selected 1'])
    shot('03-selection')
    tap(confirm)
    for _ in range(6):
        if any(n['package'] == PACKAGE and 'Photo, ' in n['content-desc'] and
               'Preparing' not in n['content-desc'] for n in nodes()):
            shot('04-composer')
            return
        time.sleep(1)
    raise RuntimeError('No prepared image in the composer')


if __name__ == '__main__':
    capture()
