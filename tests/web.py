from pathlib import Path
from playwright.sync_api import sync_playwright, expect
import shutil
site = Path(__file__).resolve().parents[1] / 'docs'
import json
with sync_playwright() as api:
    b = api.chromium.launch(executable_path=shutil.which('chromium'))
    p = b.new_page(viewport={'width': 1366, 'height': 850})
    errors = []
    p.on('pageerror', lambda error: errors.append(error))
    p.route('http://localhost:3000/docs/**', lambda r: r.fulfill(path=site / r.request.url.split('/')[-1]))
    p.goto('http://localhost:3000/docs/index.html')
    for w, h in [(1366, 850), (390, 844), (320, 660), (768, 900), (1080, 800)]:
        p.set_viewport_size({'width': w, 'height': h})
        assert p.evaluate('document.documentElement.scrollWidth') == w
    for i in range(3):
        p.locator('#cards button').nth(i).click()
        for j in range(4):
            p.click('#next')
        p.click('#back')
    calls = []

    def reply(r):
        assert r.request.headers['authorization'] == 'Bearer dummy'
        calls.append(r.request.post_data_json)
        if len(calls) == 3:
            return r.fulfill(status=429)
        r.fulfill(json={'choices': [{'message': {'content': json.dumps({'steps': [dict(title='Example', explanation='<b>Test</b>', diagram=['one', 'two'])]})}}]})
    p.route('https://openrouter.ai/**', reply)
    for i in range(3):
        p.locator('#modes button').nth(i).click()
        p.fill('#question', 'test')
        p.click('#teach')
        if not i:
            p.fill('#key', 'dummy')
            p.click('button[value=save]')
        if i == 2:
            expect(p.locator('#status')).to_contain_text('Rate limit')
        if i < 2:
            expect(p.locator('#progress')).to_have_text(f'Step {i+1} of {i+1}')
            expect(p.locator('#board p')).to_have_text('<b>Test</b>')
    assert 'Rate limit' in p.inner_text('#status')
    assert len(json.loads(calls[1]['messages'][1]['content'])['recentBoard']) == 1
    p.evaluate("() => {\n   document.getElementById('teach').click();\n   document.getElementById('teach').click();\n }")
    assert p.inner_text('#teach') == 'Teach me'
    assert not errors, errors
    b.close()
    print('PASS')
