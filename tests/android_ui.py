"""Run against a disposable Android emulator with adb on PATH."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True)


def screen():
    adb('shell', 'uiautomator', 'dump', '/sdcard/board.xml')
    return list(ET.fromstring(adb('exec-out', 'cat', '/sdcard/board.xml')).iter('node'))


def find(text, scroll=False):
    for attempt in range(9):
        nodes = screen()
        # A previous-version install can get the real update prompt on launch.
        later = next((node for node in nodes if node.get('text', '').lower() == 'later'), None)
        if later is not None:
            tap(later)
            continue
        for node in nodes:
            if text in node.get('text', ''):
                return node
        if scroll:
            adb('shell', 'input', 'swipe', '400', '1500', '400', '600', '400')
        else:
            time.sleep(1)
    raise AssertionError((text, [n.get('text') for n in nodes]))


def tap(node):
    x, y, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
    adb('shell', 'input', 'tap', str((x+right)//2), str((y+bottom)//2))


adb('install', '-r', '/tmp/previous.apk')
adb('shell', 'wm', 'size', '1080x1920')
adb('shell', 'wm', 'density', '420')
adb('shell', 'am', 'start', '-W', '-n', 'ai.ahaboard.app/.MainActivity')
for label in ['Exam Prep', 'Homework', 'Topic', 'Guide', 'Back', 'API & Settings']:
    tap(find(label))
tap(find('OpenRouter', True))
find('openrouter/free', True)
toggle = find('Check for updates on launch', True)
assert toggle.get('checked') == 'true'
tap(toggle)
assert find('Check for updates on launch').get('checked') == 'false'
find('Save Settings', True)
tap(find('Save Settings'))
# Exercise an in-place package upgrade and verify preferences survive it.
adb('install', '-r', 'android/ahaboard.apk')
adb('shell', 'am', 'start', '-W', '-n', 'ai.ahaboard.app/.MainActivity')
tap(find('Revise'))
tap(find('Guide'))
tap(find('Try a sample lesson'))
find('Sample lesson')
tap(find('Search · KTU'))
find('Find notes & papers')
adb('shell', 'input', 'keyevent', '4')
tap(find('API & Settings'))
find('Save Settings', True)
assert find('Check for updates on launch').get('checked') == 'false'
tap(find('Check for Updates'))
find('latest version')
tap(find('Save Settings', True))
tap(find('API & Settings'))
assert find('Check for updates on launch', True).get('checked') == 'false'
print('Android UI tests passed')
