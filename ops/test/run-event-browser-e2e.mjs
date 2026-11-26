import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { once } from 'node:events';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const webDir = resolve(process.argv[2]);
const requireFromWeb = createRequire(resolve(webDir, 'package.json'));
const { chromium } = requireFromWeb('playwright');
const fixture = JSON.parse(readFileSync(0, 'utf8'));
const origin = 'http://127.0.0.1:5186';
const api = new URL(fixture.apiOrigin);
assert.equal(api.hostname, '127.0.0.1');
assert.equal(api.protocol, 'http:');
assert.ok(api.port && api.origin === fixture.apiOrigin);

const buildDir = mkdtempSync(resolve(tmpdir(), 'boardbuddy-browser-build-'));
const vite = resolve(webDir, 'node_modules/vite/bin/vite.js');
const env = {
    ...process.env,
    VITE_API_BASE_URL: `${api.origin}/api`,
    VITE_OPERATING_MODE_OVERRIDE: 'OFF_SEASON',
    VITE_KAKAO_JAVASCRIPT_KEY: '',
    VITE_NAVER_CLIENT_ID: '',
    VITE_GLITCHTIP_DSN: '',
};
let server;
let browser;
let context;
try {
    execFileSync(process.execPath, [vite, 'build', '--outDir', buildDir, '--emptyOutDir'], {
        cwd: webDir, env, timeout: 60_000, stdio: ['ignore', 'ignore', 'inherit'],
    });
    server = spawn(process.execPath, [vite, 'preview', '--outDir', buildDir, '--host', '127.0.0.1',
        '--port', '5186', '--strictPort'], { cwd: webDir, env, stdio: ['ignore', 'ignore', 'inherit'] });
    await waitForPreview(server);

    browser = await chromium.launch();
    context = await browser.newContext({ timezoneId: 'Asia/Seoul', serviceWorkers: 'block' });
    await context.tracing.start({ screenshots: true, snapshots: true });
    const page = await context.newPage();
    page.setDefaultTimeout(10_000);
    await context.route('**/*', route => {
        const requestOrigin = new URL(route.request().url()).origin;
        return requestOrigin === origin || requestOrigin === api.origin ? route.continue() : route.abort();
    });
    await context.addInitScript(({ accountId, accessToken }) => {
        localStorage.setItem('accountId', String(accountId));
        localStorage.setItem('accessToken', accessToken);
        localStorage.setItem('autoLogin', 'true');
    }, { accountId: fixture.accountId, accessToken: fixture.accessToken });
    page.on('dialog', dialog => dialog.accept());

    await page.goto(`${origin}/?view=event_detail&eventId=${fixture.eventId}`);
    await page.getByRole('heading', { name: fixture.eventTitle, exact: true }).waitFor();
    const joinButton = page.getByRole('button', { name: '참여 신청하기', exact: true });
    const joined = page.getByText('이 이벤트에 참여하고 있습니다.', { exact: true });

    await joinButton.click();
    await expectSuccessfulPost(page, 'join', () =>
        page.getByRole('button', { name: '이번만 동의하고 진행', exact: true }).click());
    await joined.waitFor();
    await page.reload();
    await joined.waitFor();

    await expectSuccessfulPost(page, 'cancel', () =>
        page.getByRole('button', { name: '이벤트에서 나가기', exact: true }).click());
    await joinButton.waitFor();
    await page.reload();
    await joinButton.waitFor();
} catch (error) {
    await context?.tracing.stop({ path: 'build/browser-e2e/event-trace.zip' }).catch(traceError => {
        console.error('Could not save browser failure trace', traceError.message);
    });
    throw error;
} finally {
    try {
        await browser?.close();
    } finally {
        if (server && server.exitCode === null && server.signalCode === null) {
            const stopped = once(server, 'exit');
            server.kill();
            await stopped;
        }
        rmSync(buildDir, { recursive: true, force: true });
    }
}

async function waitForPreview(process) {
    for (let attempt = 0; attempt < 100 && process.exitCode === null; attempt++) {
        const response = await fetch(origin, { signal: AbortSignal.timeout(500) }).catch(() => null);
        if (response?.ok) return;
        await delay(100);
    }
    throw new Error('BoardBuddy Web preview did not start on port 5186');
}

async function expectSuccessfulPost(page, action, click) {
    const path = `/api/events/${fixture.eventId}/${action}`;
    const [response] = await Promise.all([
        page.waitForResponse(response => response.url() === api.origin + path
            && response.request().method() === 'POST'),
        click(),
    ]);
    assert.ok(response.ok(), `${action} returned HTTP ${response.status()}`);
}
