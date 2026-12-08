import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path('smoke')
OUT.mkdir(exist_ok=True)
PACKAGE = 'com.onyx.music'
ACTIVITY = PACKAGE + '/com.metrolist.music.MainActivity'


def adb(*args, check=True):
    return subprocess.run(['adb', *args], check=check, capture_output=True, timeout=45).stdout


def snapshot(name, recovered_launcher=False):
    (OUT / (name + '.png')).write_bytes(adb('exec-out', 'screencap', '-p'))
    adb('shell', 'uiautomator', 'dump', '/sdcard/onyx-window.xml')
    xml = adb('exec-out', 'cat', '/sdcard/onyx-window.xml')
    (OUT / (name + '.xml')).write_bytes(xml)
    root = ET.fromstring(xml)
    if any(n.get('resource-id') == 'android:id/alertTitle' and n.get('text') == "Pixel Launcher isn't responding" for n in root.iter('node')):
        assert not recovered_launcher, 'Pixel Launcher remained unresponsive after one recovery'
        close = next(n for n in root.iter('node') if n.get('resource-id') == 'android:id/aerr_close')
        b = [int(v) for v in re.findall(r'\d+', close.get('bounds', ''))]
        assert len(b) == 4, 'Missing launcher-dialog dismissal bounds'
        print('Emulator recovery: dismissing Pixel Launcher ANR; app ANRs remain failures')
        (OUT / (name + '-launcher-anr.xml')).write_bytes(xml)
        adb('shell', 'input', 'tap', str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
        time.sleep(2)
        return snapshot(name, recovered_launcher=True)
    return root


def tap_label(root, label):
    matches = []
    for node in root.iter('node'):
        text = (node.get('text', '') + ' ' + node.get('content-desc', '')).strip().lower()
        bounds = [int(x) for x in re.findall(r'\d+', node.get('bounds', ''))]
        if label in text and len(bounds) == 4:
            matches.append(bounds)
    if not matches:
        raise AssertionError('Missing visible control: ' + label)
    left, top, right, bottom = max(matches, key=lambda b: b[3])
    adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
    time.sleep(2)


def scroll_to_label(root, label, name='find-control', max_swipes=6):
    width, height = map(int, re.search(r'(\d+)x(\d+)', adb('shell', 'wm', 'size').decode()).groups())
    for attempt in range(max_swipes + 1):
        if any(label.lower() in (n.get('text', '') + ' ' + n.get('content-desc', '')).lower()
               for n in root.iter('node')):
            return root
        if attempt == max_swipes:
            break
        adb('shell', 'input', 'swipe', str(width // 2), str(int(height * .76)),
            str(width // 2), str(int(height * .38)), '350')
        time.sleep(.5)
        root = snapshot(name + '-' + str(attempt))
    raise AssertionError('Missing control after scrolling: ' + label)


if os.environ.get('GITHUB_REF_NAME') == 'feat/sonet-black-glass':
    adb('shell', 'wm', 'size', '822x1800')
    adb('shell', 'wm', 'density', '320')

adb('install', '-r', 'dist/Sonet.apk')
adb('shell', 'pm', 'grant', PACKAGE, 'android.permission.POST_NOTIFICATIONS', check=False)
adb('logcat', '-c')
adb('shell', 'am', 'start', '-W', '-n', ACTIVITY)
time.sleep(10)
assert adb('shell', 'pidof', PACKAGE).strip(), 'App terminated during launch'
if globals().get('VIDEO_PROBE_ONLY', False):
    # Emulator radio commands do not always disable its virtual default network.
    # Drop only this disposable app UID's packets to exercise a stalled request.
    adb('root')
    adb('wait-for-device')
    package_info = adb('shell', 'cmd', 'package', 'list', 'packages', '-U', PACKAGE).decode()
    uid = re.search(r'uid:(\d+)', package_info).group(1)
    rule = ['OUTPUT', '-m', 'owner', '--uid-owner', uid, '-j', 'DROP']
    adb('shell', 'iptables', '-I', *rule)
    adb('shell', 'ip6tables', '-I', *rule, check=False)
    try:
        adb('shell', 'am', 'force-stop', PACKAGE)
        adb('shell', 'am', 'start', '-W', '-n', ACTIVITY)
        time.sleep(28)
        offline = snapshot('00-offline-home-recovery')
        assert any('YouTube connection detail:' in n.get('text', '') for n in offline.iter('node')), 'Blocked Home did not leave its loading skeleton with a diagnostic'
        assert any('try again' in n.get('text', '').lower() for n in offline.iter('node')), 'Blocked Home has no retry action'
        assert adb('shell', 'pidof', PACKAGE).strip(), 'App stopped during offline Home recovery'
        print('PASS: blocked YouTube requests exit Home loading and show an actionable connection diagnostic')
        for page, url in [
            ('search', 'https://music.youtube.com/search?q=SonetNetworkCheck'),
            ('artist', 'https://music.youtube.com/channel/UC-sonet-network-check'),
        ]:
            adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', url, '-n', ACTIVITY)
            time.sleep(28)
            failed_page = snapshot('00-offline-' + page + '-recovery')
            assert any('Could not load this YouTube page.' in n.get('text', '') for n in failed_page.iter('node')), page + ' did not display its request error'
            assert any('YouTube connection detail:' in n.get('text', '') for n in failed_page.iter('node')), page + ' lost its request diagnostic'
            assert any('try again' in n.get('text', '').lower() for n in failed_page.iter('node')), page + ' has no retry action'
        print('PASS: stalled search and artist pages exit loading and offer retry')
    finally:
        adb('shell', 'iptables', '-D', *rule, check=False)
        adb('shell', 'ip6tables', '-D', *rule, check=False)
    adb('shell', 'am', 'force-stop', PACKAGE)
    adb('shell', 'am', 'start', '-W', '-n', ACTIVITY)
    time.sleep(3)

if not globals().get('VIDEO_PROBE_ONLY', False):
    home = snapshot('01-home')
    tap_label(home, 'account')
    account = snapshot('01-account')
    assert any(n.get('text', '').lower() in ('log in', 'login') for n in account.iter('node')), 'Profile is missing the sign-in action'
    tap_label(account, 'settings')
    settings = snapshot('01-settings')
    tap_label(settings, 'appearance')
    appearance = snapshot('01-appearance')
    if os.environ.get('GITHUB_REF_NAME') == 'feat/sonet-black-glass':
        assert any(node.get('text') == 'Sonet Studio' for node in appearance.iter('node')), 'Sonet Studio is missing'
        tap_label(scroll_to_label(appearance, 'player layout', '01-find-layout'), 'player layout')
        picker = snapshot('01-studio-layout')
        tap_label(picker, 'immersive')
        changed = snapshot('01-studio-immersive')
        assert any(node.get('text') == 'Immersive' for node in changed.iter('node')), 'Studio layout update was not applied'
        tap_label(scroll_to_label(changed, 'restore appearance defaults', '01-find-reset'), 'restore appearance defaults')
        defaults = scroll_to_label(snapshot('01-studio-reset'), 'player layout', '01-find-default-layout')
        assert any(node.get('text') == 'Classic' for node in defaults.iter('node')), 'Studio defaults were not restored'

    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1)
    if os.environ.get('GITHUB_REF_NAME') == 'feat/sonet-black-glass':
        setting_list = snapshot('01-settings-return')
        tap_label(scroll_to_label(setting_list, 'equalizer', '01-find-equalizer'), 'equalizer')
        eq = snapshot('01-equalizer')
        assert any(n.get('text', '') == '60' for n in eq.iter('node')), 'Native equalizer controls are missing'
        adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
        time.sleep(1)
        adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
        time.sleep(1)
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1)
    home = snapshot('01-home-return')
    tap_label(home, 'library')
    library = snapshot('02-library')
    for index, tab in enumerate(['home', 'library', 'home', 'library']):
        root = library
        matches = []
        for node in root.iter('node'):
            if tab in (node.get('text', '').lower(), node.get('content-desc', '').lower()):
                bounds = [int(v) for v in re.findall(r'\d+', node.get('bounds', ''))]
                if len(bounds) == 4:
                    matches.append(bounds)
        assert matches, 'Missing navigation tab: ' + tab
        left, top, right, bottom = max(matches, key=lambda b: b[3])
        adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
        time.sleep(.06)
        (OUT / ('02-transition-' + str(index) + '.png')).write_bytes(adb('exec-out', 'screencap', '-p'))
    time.sleep(.4)
    library = snapshot('02-after-interrupted-tabs')
    assert not any(n.get('text', '') == 'Made for your next favorite song.' for n in library.iter('node')), 'Home remained over the Library after tab navigation'

    assert any(
        node.get('selected') == 'true' and any(
            'library' in (child.get('text', '') + child.get('content-desc', '')).lower()
            for child in node.iter('node')
        ) for node in library.iter('node')
    ), 'Library tab did not become selected'
    adb('shell', 'settings', 'put', 'system', 'accelerometer_rotation', '0')
    if os.environ.get('GITHUB_REF_NAME') != 'feat/sonet-black-glass':
        adb('shell', 'settings', 'put', 'system', 'user_rotation', '1')
        time.sleep(3)
        snapshot('03-library-landscape')
    adb('shell', 'settings', 'put', 'system', 'user_rotation', '0')
    time.sleep(2)
    tap_label(scroll_to_label(snapshot('04-library-portrait'), 'search', '04-library-search'), 'search')
    search = snapshot('05-search')
    assert any(n.get('class', '').endswith('EditText') for n in search.iter('node')), 'Search input did not open'
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    adb('shell', 'am', 'start', '-W', '-n', ACTIVITY, '-a', 'android.intent.action.VIEW', '-d', 'https://music.youtube.com/channel/UC0WP5P-ufpRfjbNrmOWwLBQ')
    time.sleep(10)
    artist = snapshot('06-artist')
    assert any(n.get('resource-id', '') == 'onyx_artist' for n in artist.iter('node')), 'Artist screen did not open'
    if os.environ.get('GITHUB_REF_NAME') == 'feat/sonet-black-glass':
        tap_label(artist, 'home')
        home = snapshot('07-home-catalog')
        for attempt in range(2):
            if any('YouTube could not be loaded' in n.get('text', '') for n in home.iter('node')):
                tap_label(home, 'try again')
                time.sleep(8)
                home = snapshot('07-home-catalog')
            else:
                break
    log = adb('logcat', '-d').decode(errors='replace')
    (OUT / 'logcat.txt').write_text(log)
    assert adb('shell', 'pidof', PACKAGE).strip(), 'App terminated after navigation'
    assert 'FATAL EXCEPTION' not in log or 'Process: ' + PACKAGE not in log, 'App crashed; inspect logcat'
    print('PASS: signed release installed; home, library, search and artist navigation exercised')
